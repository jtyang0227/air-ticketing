import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 조회가 예약보다 1,000배 많은 날을 만든다. 정해진 빠르기로 항공편을 찾고, 1,000번에 한 번은 방금 본 편을 그 값으로 예약한다.
 * 기다린 시간은 보내기로 한 때부터 잰다. 서버가 밀려서 늦게 보낸 요청도 그만큼 더 기다린 것으로 센다.
 * 실행: java load/LookDay.java [초당 조회 수, 쉼표로 여러 단계] [단계마다 몇 초] [서버 주소] [노선, 쉼표로 여러 개] [며칠치]
 */
public class LookDay {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final int LOOKS_PER_BOOKING = 1000;
    static final int WORKERS = 400;
    static String server;
    static String[] routes;
    static int days;

    record Answer(int status, String body) {
    }

    record Choice(long flightId, String bookingClass, long total) {
    }

    /** 한 단계에서 모은 것. */
    static class Seen {
        final ConcurrentLinkedQueue<Long> looks = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Long> bookings = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Long> late = new ConcurrentLinkedQueue<>();
        /** 첫 조회를 보내기로 한 때부터 마지막 조회의 답이 온 때까지. */
        final AtomicLong lookedFor = new AtomicLong();
        final AtomicInteger failed = new AtomicInteger();
        final AtomicInteger noSeats = new AtomicInteger();
        final AtomicInteger wrongPrice = new AtomicInteger();
    }

    public static void main(String[] a) throws Exception {
        String[] rates = (a.length > 0 ? a[0] : "500,1000,2000").split(",");
        int seconds = a.length > 1 ? Integer.parseInt(a[1]) : 10;
        server = a.length > 2 ? a[2] : "http://127.0.0.1:8080";
        routes = (a.length > 3 ? a[3] : "GMP-CJU,CJU-GMP,PUS-CJU,CJU-PUS").split(",");
        days = a.length > 4 ? Integer.parseInt(a[4]) : 28;

        stage(500, 15);   // 막 켜진 서버가 몸을 푸는 시간은 세지 않는다
        for (String rate : rates) {
            int perSecond = Integer.parseInt(rate);
            long before = borrowed();
            Seen seen = stage(perSecond, seconds);
            long calls = borrowed() - before;
            System.out.printf("초당 %,d번 찾기로 하고 %d초: 실제로 초당 %,.0f번. 조회 %s%n", perSecond, seconds, seen.looks.size() * 1e9 / seen.lookedFor.get(), spread(seen.looks));
            System.out.printf("  예약 %d건 %s. 좌석이 있다고 보고 눌렀는데 없음 %d, 본 값과 다름 %d, 실패한 요청 %d%n",
                    seen.bookings.size(), spread(seen.bookings), seen.noSeats.get(), seen.wrongPrice.get(), seen.failed.get());
            System.out.printf("  데이터베이스 연결을 빌린 횟수 %,d번(예약 하나에 %,d번). 예약이 끝난 뒤 조회에 보일 때까지 %s%n",
                    calls, calls / Math.max(1, seen.bookings.size()), spread(seen.late));
        }
    }

    static Seen stage(int perSecond, int seconds) throws Exception {
        Seen seen = new Seen();
        int total = perSecond * seconds;
        AtomicInteger next = new AtomicInteger();
        long start = System.nanoTime() + 50_000_000L;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < WORKERS; w++) {
                pool.submit(() -> {
                    for (int i = next.getAndIncrement(); i < total; i = next.getAndIncrement()) {
                        long due = start + (long) (i * 1e9 / perSecond);
                        long wait = due - System.nanoTime();
                        if (wait > 0) {
                            Thread.sleep(Duration.ofNanos(wait));
                        }
                        look(seen, start, due, i % LOOKS_PER_BOOKING == LOOKS_PER_BOOKING / 2);
                    }
                    return null;
                });
            }
        }
        return seen;
    }

    static void look(Seen seen, long start, long due, boolean books) throws InterruptedException {
        var pick = ThreadLocalRandom.current();
        String[] route = routes[pick.nextInt(routes.length)].split("-");
        String path = "/api/flights?origin=%s&destination=%s&seats=1&date=%s".formatted(route[0], route[1],
                LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(pick.nextInt(3, 3 + days)));
        Answer list = ask("GET", path, null);
        if (list.status() != 200) {
            seen.failed.incrementAndGet();
            return;
        }
        seen.looks.add(ms(due));
        seen.lookedFor.accumulateAndGet(System.nanoTime() - start, Math::max);
        if (!books) {
            return;
        }
        List<Choice> open = Pattern.compile("\\{\"flightId\":(\\d+).*?\"classes\":\\[(.*?)]").matcher(list.body()).results()
                .flatMap(f -> Pattern.compile("\\{[^}]+}").matcher(f.group(2)).results().map(c -> c.group())
                        .filter(c -> !text(c, "bookableSeats").equals("0"))
                        .map(c -> new Choice(Long.parseLong(f.group(1)), text(c, "bookingClass"), Long.parseLong(text(c, "total"))))).toList();
        if (open.isEmpty()) {
            return;
        }
        Choice mine = open.get(pick.nextInt(open.size()));
        long asked = System.nanoTime();
        Answer held = ask("POST", "/api/pnrs", ("{\"segments\":[{\"flightId\":%d,\"bookingClass\":\"%s\"}],\"passengers\":[{\"type\":\"ADULT\",\"lastName\":\"HONG\","
                + "\"firstName\":\"GILDONG\"}],\"contactPhone\":\"010-0000-0000\",\"expectedTotal\":%d}").formatted(mine.flightId(), mine.bookingClass(), mine.total()),
                "Idempotency-Key", UUID.randomUUID().toString());
        seen.bookings.add(ms(asked));
        if (held.body().contains("NO_SEATS")) {
            seen.noSeats.incrementAndGet();
        } else if (held.body().contains("PRICE_CHANGED")) {
            seen.wrongPrice.incrementAndGet();
        } else if (held.status() != 201) {
            seen.failed.incrementAndGet();
        } else {
            showsUp(seen, path, list.body(), mine);
        }
    }

    /** 9석 아래로 남은 등급을 예약했으면, 줄어든 좌석 수가 조회에 보일 때까지 다시 찾는다. */
    static void showsUp(Seen seen, String path, String before, Choice mine) throws InterruptedException {
        int had = seats(before, mine);
        if (had >= 9) {
            return;
        }
        long from = System.nanoTime();
        while (seats(ask("GET", path, null).body(), mine) >= had) {
            if (ms(from) > 120_000) {
                throw new IllegalStateException("줄어든 좌석이 2분 동안 보이지 않습니다: " + mine);
            }
            Thread.sleep(10);
        }
        seen.late.add(ms(from));
    }

    static int seats(String list, Choice mine) {
        Matcher m = Pattern.compile("\\{\"flightId\":" + mine.flightId() + ",.*?\"bookingClass\":\"" + mine.bookingClass() + "\".*?\"bookableSeats\":(\\d+)").matcher(list);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    static long borrowed() throws InterruptedException {
        Matcher m = Pattern.compile("\"COUNT\",\"value\":([0-9.E]+)").matcher(ask("GET", "/actuator/metrics/hikaricp.connections.acquire", null).body());
        return m.find() ? (long) Double.parseDouble(m.group(1)) : 0;
    }

    static Answer ask(String method, String path, String body, String... headers) throws InterruptedException {
        var b = HttpRequest.newBuilder(URI.create(server + path)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            b.headers(headers);
        }
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(r.statusCode(), r.body());
        } catch (IOException e) {
            return new Answer(0, e.toString());
        }
    }

    static long ms(long from) {
        return (System.nanoTime() - from) / 1_000_000;
    }

    static String spread(ConcurrentLinkedQueue<Long> times) {
        List<Long> sorted = times.stream().sorted().toList();
        return sorted.isEmpty() ? "없음" : "가운데 값 %,dms, 100번 가운데 95번은 %,dms 안, 가장 길게 %,dms"
                .formatted(sorted.get(sorted.size() / 2), sorted.get(sorted.size() * 95 / 100), sorted.getLast());
    }

    static String text(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException(name + " 없음: " + json);
        }
        return m.group(1);
    }
}
