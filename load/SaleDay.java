import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 특가가 열리는 순간을 흉내 낸다. 특가 손님이 한꺼번에 몰리는 동안, 다른 편을 사는 일반 손님의 응답 시간도 함께 잰다.
 * 기다린 시간은 누르기로 한 때부터 센다. 부하 도구가 바빠 늦게 보낸 만큼도 기다린 시간에 들어가므로, 얼마나 늦었는지를 함께 적는다.
 * 실행: java load/SaleDay.java [인원] [line|direct] [특가 좌석] [서버 주소, 쉼표로 여러 개] [기록할 파일]
 *   line: 대기열에 서서 차례가 되면 예약한다.
 *   direct: 대기열 없이 모두 바로 예약한다(서버를 AIR_SALE_REQUIRE_LINE=false로 켜야 한다).
 *   기록할 파일을 적으면 한 명 한 명이 기다린 시간을 남긴다. 직원의 성능 화면과 둘러보기의 그림(static/crowd.json)이 그 기록이다.
 */
public class SaleDay {
    static final AtomicInteger bookingCalls = new AtomicInteger();
    static final AtomicLong latest = new AtomicLong();   // 일반 손님을 보내기로 한 때보다 가장 늦게 보낸 것
    static String[] servers = {"http://127.0.0.1:8080"};

    record Answer(int status, String body, double ms) {
    }

    /** 특가 손님 한 명의 결과: 열린 때부터 첫 응답까지, 최종 결과까지 걸린 시간 */
    record Guest(String result, double firstMs, double totalMs) {
    }

    static volatile long began;

    static double sinceOpen() {
        return (System.nanoTime() - began) / 1e6;
    }

    public static void main(String[] a) throws Exception {
        int people = a.length > 0 ? Integer.parseInt(a[0]) : 1000;
        boolean line = a.length < 2 || a[1].equals("line");
        int seats = a.length > 2 ? Integer.parseInt(a[2]) : 4;
        servers = a.length > 3 ? a[3].split(",") : servers;

        Browser staff = new Browser(0);
        String sale = staff.send("POST", "/api/practice/sales", "{\"flights\":1,\"seats\":%d,\"opensInSeconds\":1,\"minutes\":30,\"admitLimit\":20}".formatted(seats), null).body();
        long saleId = number(sale, "id");
        String wanted = body(number(sale, "flightId"), "K");
        List<Long> ordinary = ordinaryFlights(staff);
        if (ordinary.isEmpty()) {
            System.out.println("일반 손님이 살 좌석이 남지 않았습니다. 여러 번 재는 동안 다 팔린 것이니 데이터베이스를 새로 만들고 다시 재세요.");
            return;
        }

        AtomicBoolean done = new AtomicBoolean(false);
        AtomicInteger waitingForDb = new AtomicInteger(-1);   // 균형기를 거치면 이 숫자를 주지 않는다(ops/haproxy.cfg)
        List<Future<Guest>> guests = new ArrayList<>();
        List<Future<Answer>> others = new ArrayList<>();
        List<double[]> seen = new ArrayList<>();
        double total;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor(); var apart = Executors.newFixedThreadPool(101)) {
            CountDownLatch open = new CountDownLatch(1), ready = new CountDownLatch(people + 100);
            Semaphore few = new Semaphore(50);
            for (int i = 0; i < people; i++) {
                int no = i;
                guests.add(pool.submit(() -> {
                    Browser browser = new Browser(no);
                    if (no < 8000) {   // 톰캣은 연결을 8,192개까지 받는다
                        few.acquire();
                        browser.send("GET", "/api/sales/" + saleId, null, null);   // 열리기 전부터 특가 화면을 보고 있다
                        few.release();
                    }
                    ready.countDown();
                    open.await();
                    try (browser) {
                        return line ? standInLine(browser, saleId, wanted) : bookNow(browser, wanted);
                    }
                }));
            }
            for (int i = 0; i < 100; i++) {   // 특가가 열린 첫 1초 동안 0.01초마다 한 명씩. 특가 손님에게 밀리지 않게 스레드를 따로 쓴다
                int no = i;
                others.add(apart.submit(() -> {
                    try (Browser browser = new Browser(no)) {
                        browser.send("GET", "/api/fare-rules", null, null);
                        ready.countDown();
                        open.await();
                        long due = began + no * 10_000_000L;
                        Thread.sleep(Math.max(0, (due - System.nanoTime()) / 1_000_000));
                        latest.accumulateAndGet(System.nanoTime() - due, Math::max);
                        return browser.send(due, "POST", "/api/pnrs", body(ordinary.get(no % ordinary.size()), "Y"), null);
                    }
                }));
            }
            var watcher = apart.submit(() -> {
                while (!done.get()) {
                    Matcher m = Pattern.compile("\"value\":([0-9.]+)").matcher(staff.send("GET", "/actuator/metrics/hikaricp.connections.pending", null, null).body());
                    if (m.find()) {
                        waitingForDb.accumulateAndGet((int) Double.parseDouble(m.group(1)), Math::max);
                        if (began > 0) {
                            seen.add(new double[] {sinceOpen(), Double.parseDouble(m.group(1))});
                        }
                    }
                    Thread.sleep(50);
                }
                return null;
            });
            ready.await();
            Thread.sleep(1500);   // 특가는 이미 열렸다. 먼저 보낸 요청의 뒷일이 끝나기를 기다린다
            began = System.nanoTime();
            open.countDown();
            for (var g : guests) {
                g.get();
            }
            total = (System.nanoTime() - began) / 1e9;
            for (var o : others) {
                o.get();
            }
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
        System.out.printf("  일반 손님   열린 첫 1초에 %d건 %s, %s (도구가 늦게 보낸 것은 많아야 %dms)%n", other.size(), otherStatus, spread(other), latest.get() / 1_000_000);
        System.out.printf("  서버        예약 요청 %d건, DB 연결을 기다린 요청 %s%n", bookingCalls.get(), waitingForDb.get() < 0 ? "수는 재지 못함" : "최대 " + waitingForDb + "건");
        if (a.length > 4) {
            Files.writeString(Path.of(a[4]), record(line, seats, last, others, seen, waitingForDb.get()));
        }
    }

    /** waiting은 열린 때부터 0.1초마다 아직 결과를 모르는 특가 손님의 수, others는 0.01초마다 한 명씩 누른 일반 손님이 기다린 시간(ms), pending은 그때 데이터베이스 연결을 기다리던 요청의 수다. */
    static String record(boolean line, int seats, List<Double> known, List<Future<Answer>> others, List<double[]> pending, int most) throws Exception {
        List<Double> waited = new ArrayList<>();
        List<String> left = new ArrayList<>(), each = new ArrayList<>(), pool = new ArrayList<>();
        for (int tenth = 0; tenth == 0 || !left.getLast().equals("0"); tenth++) {
            int now = tenth * 100;
            left.add("" + known.stream().filter(at -> at > now).count());
        }
        for (var o : others) {
            waited.add(o.get().ms());
            each.add("%.0f".formatted(waited.getLast()));
        }
        pending.forEach(p -> pool.add("[%.0f,%.0f]".formatted(p[0], p[1])));
        waited.sort(null);
        return "{\"line\":%b,\"people\":%d,\"seats\":%d,\"calls\":%d,\"median\":%.0f,\"slow\":%.0f,\"most\":%d,\"waiting\":[%s],\"others\":[%s],\"pending\":[%s]}%n".formatted(line, known.size(), seats, bookingCalls.get(),
                waited.get(waited.size() / 2), waited.get((int) (waited.size() * 0.95)), most, String.join(",", left), String.join(",", each), String.join(",", pool));
    }

    static Guest bookNow(Browser browser, String wanted) {
        bookingCalls.incrementAndGet();
        String result = result(browser.send("POST", "/api/pnrs", wanted, null));
        return new Guest(result, sinceOpen(), sinceOpen());
    }

    static Guest standInLine(Browser browser, long saleId, String wanted) throws InterruptedException {
        Answer r = browser.send("POST", "/api/sales/" + saleId + "/line", "", null);
        double first = sinceOpen();
        while (r.body().contains("\"WAITING\"")) {
            Thread.sleep((long) (number(r.body(), "nextLookMs") * ThreadLocalRandom.current().nextDouble(0.8, 1.2)));
            r = browser.send("GET", "/api/sales/" + saleId + "/line/" + text(r.body(), "token"), null, null);
        }
        String result = r.status() != 200 ? "오류 " + r.status() : text(r.body(), "status").equals("SOLD_OUT") ? "매진" : text(r.body(), "status");
        if (result.equals("READY")) {
            bookingCalls.incrementAndGet();
            result = result(browser.send("POST", "/api/pnrs", wanted, text(r.body(), "token")));
        }
        return new Guest(result, first, sinceOpen());
    }

    static String result(Answer r) {
        return r.status() == 201 ? "성공" : r.body().contains("NO_SEATS") ? "매진" : "오류 " + r.status();
    }

    /**
     * 손님 한 명의 브라우저. 열어 둔 연결 하나로 묻고 답을 듣는다.
     * 자바의 HttpClient는 요청마다 하는 일이 많아서 8,000명이면 도구가 CPU를 다 쓰고, 일반 손님까지 몇 초 늦게 출발했다. 그래서 여기 필요한 만큼만 직접 적었다.
     */
    static final class Browser implements AutoCloseable {
        private final URI server;
        private Socket socket;
        private InputStream in;

        Browser(int no) {
            server = URI.create(servers[no % servers.length]);
        }

        Answer send(String method, String path, String body, String token) {
            return send(System.nanoTime(), method, path, body, token);
        }

        Answer send(long pressed, String method, String path, String body, String token) {
            String content = body == null ? "" : body;   // 보내는 글은 모두 아스키라 글자 수가 곧 바이트 수다
            String request = method + " " + path + " HTTP/1.1\r\nHost: " + server.getAuthority() + "\r\nContent-Type: application/json\r\nContent-Length: " + content.length()
                    + (token == null ? "" : "\r\nX-Line-Token: " + token) + "\r\n\r\n" + content;
            try {
                if (socket == null) {
                    socket = new Socket(server.getHost(), server.getPort());
                    socket.setTcpNoDelay(true);
                    socket.setSoTimeout(60_000);
                    in = new BufferedInputStream(socket.getInputStream());
                }
                socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
                return read(pressed);
            } catch (IOException e) {
                close();
                return new Answer(-1, String.valueOf(e.getMessage()), (System.nanoTime() - pressed) / 1e6);
            }
        }

        private Answer read(long pressed) throws IOException {
            int status = Integer.parseInt(line().split(" ")[1]), length = 0;
            boolean chunked = false, last = false;
            for (String header = line().toLowerCase(); !header.isEmpty(); header = line().toLowerCase()) {
                chunked |= header.startsWith("transfer-encoding:") && header.contains("chunked");
                last |= header.startsWith("connection:") && header.contains("close");
                length = header.startsWith("content-length:") ? Integer.parseInt(header.substring(15).trim()) : length;
            }
            StringBuilder body = new StringBuilder();
            if (chunked) {
                for (int size = Integer.parseInt(line(), 16); size > 0; size = Integer.parseInt(line(), 16)) {
                    body.append(new String(in.readNBytes(size), StandardCharsets.UTF_8));
                    line();
                }
                line();
            } else {
                body.append(new String(in.readNBytes(length), StandardCharsets.UTF_8));
            }
            Answer answer = new Answer(status, body.toString(), (System.nanoTime() - pressed) / 1e6);
            if (last) {
                close();
            }
            return answer;
        }

        private String line() throws IOException {
            StringBuilder line = new StringBuilder();
            for (int c = in.read(); c != '\n'; c = in.read()) {
                if (c < 0) {
                    throw new IOException("서버가 연결을 닫음");
                }
                if (c != '\r') {
                    line.append((char) c);
                }
            }
            return line.toString();
        }

        @Override
        public void close() {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (IOException e) {
                // 이미 닫혔다
            }
            socket = null;
        }
    }

    /** 앞으로 25일 가운데 일반 등급이 넉넉한 편들 */
    static List<Long> ordinaryFlights(Browser staff) {
        List<Long> ids = new ArrayList<>();
        for (int day = 1; day <= 25; day++) {
            String list = staff.send("GET", "/api/flights?origin=" + (day % 2 == 0 ? "CJU&destination=GMP" : "GMP&destination=CJU") + "&seats=9&date=" + LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(day), null, null).body();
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
