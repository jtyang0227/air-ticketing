import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 특가가 열리는 순간을 흉내 낸다. 특가 손님이 한꺼번에 몰리는 동안, 다른 편을 사는 일반 손님의 응답 시간도 함께 잰다.
 * 실행: java load/SaleDay.java [인원] [line|direct] [특가 좌석] [서버 주소, 쉼표로 여러 개]
 *   line: 대기열에 서서 차례가 되면 예약한다.
 *   direct: 대기열 없이 모두 바로 예약한다(서버를 AIR_SALE_REQUIRE_LINE=false로 켜야 한다).
 */
public class SaleDay {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(30)).build();
    static final AtomicInteger bookingCalls = new AtomicInteger();
    static String[] servers = {"http://127.0.0.1:8080"};

    record Answer(int status, String body, double ms) {
    }

    /** 특가 손님 한 명의 결과: 첫 응답까지, 최종 결과까지 걸린 시간 */
    record Guest(String result, double firstMs, double totalMs) {
    }

    public static void main(String[] a) throws Exception {
        int people = a.length > 0 ? Integer.parseInt(a[0]) : 1000;
        boolean line = a.length < 2 || a[1].equals("line");
        int seats = a.length > 2 ? Integer.parseInt(a[2]) : 4;
        servers = a.length > 3 ? a[3].split(",") : servers;

        String sale = send(0, "POST", "/api/practice/sales", "{\"flights\":1,\"seats\":%d,\"opensInSeconds\":1,\"minutes\":30,\"admitLimit\":20}".formatted(seats), null).body();
        long opened = System.nanoTime() + 2_000_000_000L; // 특가가 열린 뒤 조금 있다가 출발한다
        long saleId = number(sale, "id");
        String wanted = body(number(sale, "flightId"), "K");
        List<Long> ordinary = ordinaryFlights();
        if (ordinary.isEmpty()) {
            System.out.println("일반 손님이 살 좌석이 남지 않았습니다. 여러 번 재는 동안 다 팔린 것이니 데이터베이스를 새로 만들고 다시 재세요.");
            return;
        }

        AtomicBoolean done = new AtomicBoolean(false);
        AtomicInteger waitingForDb = new AtomicInteger();
        List<Future<Guest>> guests = new ArrayList<>();
        List<Future<Answer>> others = new ArrayList<>();
        long began;
        double total;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch open = new CountDownLatch(1);
            for (int i = 0; i < people; i++) {
                int no = i;
                guests.add(pool.submit(() -> {
                    open.await();
                    return line ? standInLine(no, saleId, wanted) : bookNow(no, wanted);
                }));
            }
            var shopper = pool.submit(() -> {
                open.await();
                for (int i = 0; i < 100; i++) { // 특가가 열린 첫 1초 동안 0.01초마다 한 명씩
                    int no = i;
                    others.add(pool.submit(() -> send(no, "POST", "/api/pnrs", body(ordinary.get(no % ordinary.size()), "Y"), null)));
                    Thread.sleep(10);
                }
                return null;
            });
            var watcher = pool.submit(() -> {
                while (!done.get()) {
                    Matcher m = Pattern.compile("\"value\":([0-9.]+)").matcher(send(0, "GET", "/actuator/metrics/hikaricp.connections.pending", null, null).body());
                    if (m.find()) {
                        waitingForDb.accumulateAndGet((int) Double.parseDouble(m.group(1)), Math::max);
                    }
                    Thread.sleep(50);
                }
                return null;
            });
            Thread.sleep(Math.max(0, (opened - System.nanoTime()) / 1_000_000));
            began = System.nanoTime();
            open.countDown();
            for (var g : guests) {
                g.get();
            }
            total = (System.nanoTime() - began) / 1e9;
            shopper.get();
            done.set(true);
            watcher.get();
        }

        Map<String, Integer> results = new TreeMap<>();
        List<Double> first = new ArrayList<>();
        List<Double> last = new ArrayList<>();
        for (var g : guests) {
            results.merge(g.get().result(), 1, Integer::sum);
            first.add(g.get().firstMs());
            last.add(g.get().totalMs());
        }
        Map<Integer, Integer> otherStatus = new ConcurrentSkipListMap<>();
        List<Double> other = new ArrayList<>();
        for (var o : others) {
            otherStatus.merge(o.get().status(), 1, Integer::sum);
            other.add(o.get().ms());
        }
        System.out.printf("[%s] 특가 %d석에 %d명, 결과 %s, 끝까지 %.1f초%n", line ? "대기열" : "바로", seats, people, results, total);
        System.out.printf("  특가 손님   첫 응답 %s | 최종 결과 %s%n", spread(first), spread(last));
        System.out.printf("  일반 손님   열린 첫 1초에 %d건 %s, %s%n", other.size(), otherStatus, spread(other));
        System.out.printf("  서버        예약 요청 %d건, DB 연결을 기다린 요청 최대 %d건%n", bookingCalls.get(), waitingForDb.get());
    }

    static Guest bookNow(int no, String wanted) {
        bookingCalls.incrementAndGet();
        Answer r = send(no, "POST", "/api/pnrs", wanted, null);
        return new Guest(result(r), r.ms(), r.ms());
    }

    static Guest standInLine(int no, long saleId, String wanted) throws InterruptedException {
        long t = System.nanoTime();
        Answer r = send(no, "POST", "/api/sales/" + saleId + "/line", "", null);
        double first = r.ms();
        while (r.body().contains("\"WAITING\"")) {
            Thread.sleep((long) (number(r.body(), "nextLookMs") * ThreadLocalRandom.current().nextDouble(0.8, 1.2)));
            r = send(no, "GET", "/api/sales/" + saleId + "/line/" + text(r.body(), "token"), null, null);
        }
        String result = r.status() != 200 ? "오류 " + r.status() : text(r.body(), "status").equals("SOLD_OUT") ? "매진" : text(r.body(), "status");
        if (result.equals("READY")) {
            bookingCalls.incrementAndGet();
            result = result(send(no, "POST", "/api/pnrs", wanted, text(r.body(), "token")));
        }
        return new Guest(result, first, (System.nanoTime() - t) / 1e6);
    }

    static String result(Answer r) {
        return r.status() == 201 ? "성공" : r.body().contains("NO_SEATS") ? "매진" : "오류 " + r.status();
    }

    static Answer send(int no, String method, String path, String body, String token) {
        var b = HttpRequest.newBuilder(URI.create(servers[no % servers.length] + path)).timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            b.header("X-Line-Token", token);
        }
        long t = System.nanoTime();
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(r.statusCode(), r.body(), (System.nanoTime() - t) / 1e6);
        } catch (IOException | InterruptedException e) {
            return new Answer(-1, String.valueOf(e.getMessage()), (System.nanoTime() - t) / 1e6);
        }
    }

    /** 앞으로 25일 가운데 일반 등급이 넉넉한 편들 */
    static List<Long> ordinaryFlights() {
        List<Long> ids = new ArrayList<>();
        for (int day = 1; day <= 25; day++) {
            String list = send(0, "GET", "/api/flights?origin=" + (day % 2 == 0 ? "CJU&destination=GMP" : "GMP&destination=CJU") + "&seats=9&date=" + LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(day), null, null).body();
            Matcher m = Pattern.compile("\"flightId\":(\\d+)(?:(?!flightId).)*?\"bookingClass\":\"Y\"[^}]*\"waitlist\":false").matcher(list);
            while (m.find()) {
                ids.add(Long.parseLong(m.group(1)));
            }
        }
        return ids;
    }

    static String body(long flightId, String bookingClass) {
        return """
                {"segments":[{"flightId":%d,"bookingClass":"%s"}],"passengers":[{"type":"ADULT","lastName":"HONG","firstName":"GILDONG"}],"contactPhone":"010-0000-0000"}"""
                .formatted(flightId, bookingClass);
    }

    static long number(String json, String name) {
        return Long.parseLong(text(json, name));
    }

    static String text(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException(name + " 없음: " + json);
        }
        return m.group(1);
    }

    static String spread(List<Double> ms) {
        List<Double> s = ms.stream().sorted().toList();
        return s.isEmpty() ? "없음" : "중간 %.0fms, 느린 쪽 5%% %.0fms, 가장 느림 %.0fms".formatted(s.get(s.size() / 2), s.get((int) (s.size() * 0.95)), s.getLast());
    }
}
