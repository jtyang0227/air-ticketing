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
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 평소처럼 손님이 오는 동안 무언가를 고장 내고, 어떤 손님까지 느려지는지 본다. 고장은 다른 창에서 낸다(docs/장애가-나면.md).
 * 손님은 서버가 느려져도 같은 빠르기로 온다. 30초를 기다려도 답이 없으면 떠난다.
 * 실행: java load/Trouble.java [몇 초] [초당 결제하는 손님] [서버 주소]
 */
public class Trouble {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final int WINDOW = 5;
    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));
    static String server;

    enum Guest { 찾기, 내_예약_보기, 그_편_예약, 다른_편_예약, 결제 }

    record Answer(int status, String body) {
    }

    record Visit(Guest guest, int second, long ms, int status) {
    }

    record Flight(long id, String no, String bookingClass, long total) {
    }

    static final ConcurrentLinkedQueue<Visit> visits = new ConcurrentLinkedQueue<>();
    static long start;

    public static void main(String[] a) throws Exception {
        int seconds = a.length > 0 ? Integer.parseInt(a[0]) : 60;
        double payments = a.length > 1 ? Double.parseDouble(a[1]) : 2;
        server = a.length > 2 ? a[2] : "http://127.0.0.1:8080";

        Flight stuck = flights(20).getFirst();
        List<Flight> others = new ArrayList<>();
        for (int day = 3; day < 20; day++) {
            others.addAll(flights(day));
        }
        String mine = text(book(others.getFirst()).body(), "locator");
        System.out.printf("10초 뒤에 고장 내 보세요. '그 편'은 %s의 %s편 %s등급, 항공편 번호는 %d입니다.%n", TODAY.plusDays(20), stuck.no(), stuck.bookingClass(), stuck.id());

        start = System.nanoTime();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> come(seconds, 50, () -> visit(Guest.찾기, "GET", "/api/flights?origin=GMP&destination=CJU&seats=1&date=" + TODAY.plusDays(ThreadLocalRandom.current().nextInt(3, 28)), null)));
            pool.submit(() -> come(seconds, 10, () -> visit(Guest.내_예약_보기, "GET", "/api/pnrs/" + mine + "?lastName=HONG", null)));
            pool.submit(() -> come(seconds, 2, () -> visit(Guest.그_편_예약, "POST", "/api/pnrs", booking(stuck), "Idempotency-Key", UUID.randomUUID().toString())));
            pool.submit(() -> come(seconds, payments, () -> {
                Flight flight = others.get(ThreadLocalRandom.current().nextInt(others.size()));
                Answer held = visit(Guest.다른_편_예약, "POST", "/api/pnrs", booking(flight), "Idempotency-Key", UUID.randomUUID().toString());
                if (held.status() == 201) {
                    visit(Guest.결제, "POST", "/api/pnrs/" + text(held.body(), "locator") + "/payment",
                            "{\"lastName\":\"HONG\",\"total\":%s,\"cardToken\":\"practice-card-1111\"}".formatted(text(held.body(), "total")), "Idempotency-Key", UUID.randomUUID().toString());
                }
            }));
        }
        System.out.println("온 때부터 답을 받을 때까지의 가운데 값. 괄호 안은 답을 받지 못한 손님이다.");
        System.out.printf("%8s", "");
        for (Guest g : Guest.values()) {
            System.out.printf(" | %-22s", g.name().replace('_', ' '));
        }
        System.out.println();
        for (int from = 0; from < seconds; from += WINDOW) {
            System.out.printf("%3d~%2d초", from, from + WINDOW);
            for (Guest g : Guest.values()) {
                int begin = from;
                List<Visit> seen = visits.stream().filter(v -> v.guest() == g && v.second() >= begin && v.second() < begin + WINDOW).toList();
                List<Long> times = seen.stream().map(Visit::ms).sorted().toList();
                long bad = seen.stream().filter(v -> v.status() == 0 || v.status() >= 500).count();
                System.out.printf(" | %-22s", times.isEmpty() ? "" : "%,dms".formatted(times.get(times.size() / 2)) + (bad == 0 ? "" : " (%d명 가운데 %d명)".formatted(seen.size(), bad)));
            }
            System.out.println();
        }
        visits.stream().filter(v -> v.status() == 0 || v.status() >= 400).collect(java.util.stream.Collectors.groupingBy(v -> v.guest() + " " + v.status(), java.util.TreeMap::new, java.util.stream.Collectors.counting()))
                .forEach((what, count) -> System.out.println("  " + what + ": " + count));
    }

    /** 앞사람이 끝났는지와 상관없이 정해진 빠르기로 온다. */
    static Void come(int seconds, double perSecond, Task task) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < seconds * perSecond; i++) {
                long wait = start + (long) (i * 1e9 / perSecond) - System.nanoTime();
                if (wait > 0) {
                    Thread.sleep(Duration.ofNanos(wait));
                }
                pool.submit(() -> {
                    task.run();
                    return null;
                });
            }
        }
        return null;
    }

    interface Task {
        void run() throws Exception;
    }

    static Answer visit(Guest guest, String method, String path, String body, String... headers) throws InterruptedException {
        long came = System.nanoTime();
        Answer answer = ask(method, path, body, headers);
        visits.add(new Visit(guest, (int) ((came - start) / 1_000_000_000L), (System.nanoTime() - came) / 1_000_000, answer.status()));
        return answer;
    }

    /** 그날 김포에서 제주로 가는 편마다 가장 비싼 등급 하나. */
    static List<Flight> flights(int day) throws InterruptedException {
        String list = ask("GET", "/api/flights?origin=GMP&destination=CJU&seats=1&date=" + TODAY.plusDays(day), null).body();
        return Pattern.compile("\\{\"flightId\":(\\d+),\"flightNo\":\"(\\w+)\".*?\"classes\":\\[(\\{.*?})").matcher(list).results()
                .map(f -> new Flight(Long.parseLong(f.group(1)), f.group(2), text(f.group(3), "bookingClass"), Long.parseLong(text(f.group(3), "total")))).toList();
    }

    static Answer book(Flight flight) throws InterruptedException {
        return ask("POST", "/api/pnrs", booking(flight), "Idempotency-Key", UUID.randomUUID().toString());
    }

    static String booking(Flight flight) {
        return ("{\"segments\":[{\"flightId\":%d,\"bookingClass\":\"%s\"}],\"passengers\":[{\"type\":\"ADULT\",\"lastName\":\"HONG\",\"firstName\":\"GILDONG\"}],"
                + "\"contactPhone\":\"010-0000-0000\",\"expectedTotal\":%d}").formatted(flight.id(), flight.bookingClass(), flight.total());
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

    static String text(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException(name + " 없음: " + json);
        }
        return m.group(1);
    }
}
