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
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 특가를 파는 동안 서버를 바꾸거나 죽여도 손님이 끝까지 살 수 있는지 본다.
 * 손님은 줄을 서고, 이름을 적고, 결제하고, 항공권을 확인한다. 요청이 끊기면 브라우저처럼 1초 뒤에 같은 요청을 다시 보낸다.
 * 그동안 다른 손님 열 명은 최저가 달력과 항공편 목록을 둘러본다.
 * 실행: java load/Restart.java [특가 좌석] [손님] [답을 잃는 비율 %] [key|nokey] [서버 주소]
 *   답을 잃는 비율: 서버는 처리했는데 손님은 답을 받지 못한 경우를 흉내 낸다. 휴대전화가 잠깐 끊길 때 생긴다.
 *   nokey: 예약에 키를 붙이지 않는다(키가 왜 필요한지 견줄 때만 쓴다).
 */
public class Restart {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final AtomicInteger requests = new AtomicInteger();
    static final AtomicInteger lost = new AtomicInteger();
    static final AtomicInteger known = new AtomicInteger();
    static final AtomicLong longest = new AtomicLong();
    static final AtomicInteger unsure = new AtomicInteger();
    static final AtomicLong slowestTicket = new AtomicLong();
    static final AtomicInteger looks = new AtomicInteger();
    static final Map<String, Integer> badLooks = new ConcurrentSkipListMap<>();
    static final Map<String, Integer> broken = new ConcurrentSkipListMap<>();
    static String server;
    static double loses;
    static boolean keyed;

    record Answer(int status, String body) {
    }

    public static void main(String[] a) throws Exception {
        int seats = a.length > 0 ? Integer.parseInt(a[0]) : 300;
        int people = a.length > 1 ? Integer.parseInt(a[1]) : 600;
        loses = a.length > 2 ? Double.parseDouble(a[2]) / 100 : 0;
        keyed = a.length < 4 || a[3].equals("key");
        server = a.length > 4 ? a[4] : "http://127.0.0.1:8000";

        String[] staff = enter();

        // 다른 서버도 새 특가를 알게 될 때까지 10초쯤 걸리므로 12초 뒤에 연다.
        String sale = send("POST", "/api/practice/sales", "{\"flights\":2,\"seats\":%d,\"opensInSeconds\":12,\"minutes\":30,\"admitLimit\":15}".formatted(seats / 2)).body();
        long id = number(sale, "id");
        List<String> flights = all(sale, "\"flightId\":(\\d+)");
        Thread.sleep(12_500);
        System.out.println("특가가 열렸습니다. 지금부터 서버를 바꾸거나 죽여 보세요.");

        List<Future<String>> guests = new ArrayList<>();
        AtomicBoolean selling = new AtomicBoolean(true);
        long began = System.nanoTime();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < people; i++) {
                int no = i;
                guests.add(pool.submit(() -> {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(5_000));
                    return visit(id, no % 2 == 0 ? flights : flights.reversed(), "010-%04d-%04d".formatted(id % 10_000, no));
                }));
            }
            for (int i = 0; i < 10; i++) {
                pool.submit(() -> {
                    while (selling.get()) {
                        lookAround();
                        think(100, 300);
                    }
                    return null;
                });
            }
            for (var g : guests) {
                g.get();
            }
            selling.set(false);
        }
        double seconds = (System.nanoTime() - began) / 1e9;
        Map<String, Integer> results = new TreeMap<>();
        for (var g : guests) {
            results.merge(g.get(), 1, Integer::sum);
        }
        int left = all(ask("GET", "/api/sales/" + id, null).body(), "\"available\":(\\d+)").stream().mapToInt(Integer::parseInt).sum();
        System.out.printf("특가 %d석에 손님 %d명, %.0f초 동안%n", seats, people, seconds);
        System.out.printf("  손님     %s%n", results);
        System.out.printf("  요청     %d건 가운데 끊긴 것 %s, 답만 잃은 것 %d건, 가장 오래 못 받은 손님 %.1f초%n", requests.get(), broken.isEmpty() ? "없음" : broken, lost.get(), longest.get() / 1e9);
        System.out.printf("  둘러보기 %d번 가운데 잘못된 답 %s%n", looks.get(), badLooks.isEmpty() ? "없음" : badLooks);
        System.out.printf("  좌석     판 것 %d석, 손님이 예약번호를 아는 것 %d석, 아무도 모르는 것 %d석%n", seats - left, known.get(), seats - left - known.get());
        System.out.printf("  결제     결과를 모르게 된 손님 %d명, 결제부터 항공권까지 가장 오래 걸린 손님 %.0f초%n", unsure.get(), slowestTicket.get() / 1e9);
        System.out.printf("  정산     %s%n", settle(staff));
    }

    /** 손님 한 명이 줄을 서서 항공권을 받을 때까지. */
    static String visit(long sale, List<String> flights, String phone) throws InterruptedException {
        Answer place = ask("POST", "/api/sales/" + sale + "/line", "");
        while (place.body().contains("\"WAITING\"")) {
            Thread.sleep(number(place.body(), "nextLookMs"));
            place = ask("GET", "/api/sales/" + sale + "/line/" + text(place.body(), "token"), null);
        }
        if (!place.body().contains("\"READY\"")) {
            return place.body().contains("SOLD_OUT") ? "매진" : "줄 오류 " + place.status();
        }
        think(1000, 3000);   // 이름과 연락처를 적는 시간
        Answer booked = book(flights.getFirst(), phone, text(place.body(), "token"));
        if (booked.body().contains("NO_SEATS")) {
            booked = book(flights.getLast(), phone, text(place.body(), "token"));   // 고른 편이 매진이면 다른 편을 고른다
        }
        if (booked.status() != 201) {
            return booked.body().contains("NO_SEATS") ? "매진" : "예약 못 함 " + (booked.status() == -1 ? "" : text(booked.body(), "code"));
        }
        known.incrementAndGet();
        String locator = text(booked.body(), "locator");
        think(500, 1500);    // 카드를 고르는 시간
        long pressed = System.nanoTime();
        for (int card = 0; card < 5; card++) {
            Answer trip = ask("POST", "/api/pnrs/" + locator + "/payment", "{\"lastName\":\"HONG\",\"total\":%s,\"cardToken\":\"practice-card-1111\"}".formatted(text(booked.body(), "total")),
                    "Idempotency-Key", UUID.randomUUID().toString());
            if (trip.body().contains("\"status\":\"TICKETING\"")) {
                unsure.incrementAndGet();
            }
            while (trip.body().contains("\"status\":\"TICKETING\"")) {   // 결제 결과를 확인하는 중이다
                Thread.sleep(2000);
                trip = ask("GET", "/api/pnrs/" + locator + "?lastName=HONG", null);
            }
            if (trip.body().contains("\"status\":\"TICKETED\"")) {
                slowestTicket.accumulateAndGet(System.nanoTime() - pressed, Math::max);
                return "발권";
            }
            if (!trip.body().contains("\"status\":\"HELD\"") && !trip.body().contains("PAYMENT_FAILED")) {
                return "결제 못 함 " + trip.status() + " " + trip.body().substring(0, Math.min(80, trip.body().length()));
            }
        }
        return "결제 못 함";
    }

    static void lookAround() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        for (String path : List.of("/api/fares/calendar?origin=GMP&destination=CJU&days=31&from=" + today,
                "/api/flights?origin=GMP&destination=CJU&seats=1&date=" + today.plusDays(ThreadLocalRandom.current().nextInt(1, 29)))) {
            looks.incrementAndGet();
            int status = send("GET", path, null).status();
            if (status != 200) {
                badLooks.merge((path.contains("calendar") ? "달력 " : "목록 ") + status, 1, Integer::sum);
            }
        }
    }

    static Answer book(String flight, String phone, String token) throws InterruptedException {
        String body = """
                {"segments":[{"flightId":%s,"bookingClass":"K"}],"passengers":[{"type":"ADULT","lastName":"HONG","firstName":"GILDONG"}],"contactPhone":"%s"}""".formatted(flight, phone);
        return keyed ? ask("POST", "/api/pnrs", body, "X-Line-Token", token, "Idempotency-Key", UUID.randomUUID().toString())
                : ask("POST", "/api/pnrs", body, "X-Line-Token", token);
    }

    /** 끊기면 1초 뒤에 같은 요청을 같은 키로 다시 보낸다. */
    static Answer ask(String method, String path, String body, String... headers) throws InterruptedException {
        long began = System.nanoTime();
        for (int i = 0; i < 60; i++) {
            Answer answer = send(method, path, body, headers);
            boolean cut = answer.status() == -1 || answer.status() >= 502 && !answer.body().contains("\"code\"");
            if (!cut && method.equals("POST") && ThreadLocalRandom.current().nextDouble() < loses) {
                lost.incrementAndGet();
                cut = true;
            }
            if (!cut) {
                longest.accumulateAndGet(System.nanoTime() - began, Math::max);
                return answer;
            }
            Thread.sleep(1000);
        }
        return new Answer(-1, "");
    }

    static Answer send(String method, String path, String body, String... headers) {
        var b = HttpRequest.newBuilder(URI.create(server + path)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            b.headers(headers);
        }
        requests.incrementAndGet();
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 502 && !r.body().contains("\"code\"")) {
                broken.merge("응답 " + r.statusCode(), 1, Integer::sum);
            }
            return new Answer(r.statusCode(), r.body());
        } catch (IOException | InterruptedException e) {
            broken.merge("연결 끊김", 1, Integer::sum);
            return new Answer(-1, "");
        }
    }

    /** 직원 주소는 로그인해야 열린다. 연습용 당직 책임자로 들어가서, 직원의 요청에 붙일 쿠키와 표를 돌려준다. */
    static String[] enter() throws Exception {
        String password = text(ask("GET", "/api/practice/staff", null).body(), "password");
        String cookie = "", token = "none";
        for (String form : new String[] {null, "loginId=night&password=" + password, null}) {   // 표를 받고, 들어가고, 바뀐 표를 다시 받는다
            var request = HttpRequest.newBuilder(URI.create(server + "/api/staff/" + (form == null ? "me" : "login"))).header("Cookie", cookie + "; XSRF-TOKEN=" + token);
            if (form != null) {
                request.header("X-XSRF-TOKEN", token).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form));
            }
            for (String line : HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).headers().allValues("Set-Cookie")) {
                String[] pair = line.split(";")[0].split("=", 2);
                if (pair[0].equals("ZXSTAFF")) {
                    cookie = "ZXSTAFF=" + pair[1];
                } else if (!pair[1].isEmpty()) {
                    token = pair[1];
                }
            }
        }
        return new String[] {"Cookie", cookie + "; XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token};
    }

    /** 결과를 모르는 결제는 30초 뒤부터 20초마다 확인하므로, 1분 넘게 기다려 본다. 직원은 서버를 바꾸기 전에 들어왔으므로, 여기까지 오면 로그인도 이어진 것이다. */
    static String settle(String[] staff) throws InterruptedException {
        String path = "/api/settlements/" + LocalDate.now(ZoneId.of("Asia/Seoul"));
        for (int i = 0; ; i++) {
            Answer answer = ask("GET", path, null, staff);
            if (answer.status() != 200) {
                return "직원의 로그인이 이어지지 않아 확인하지 못함 " + answer;
            }
            int open = all(answer.body(), "\"reason\":\"(\\w+)\"").size();
            if (open == 0) {
                return i == 0 ? "세 기록이 같음" : i * 5 + "초 뒤에 세 기록이 같아짐";
            }
            if (i == 18) {
                return "맞지 않는 거래 " + open + "건";
            }
            Thread.sleep(5000);
        }
    }

    static void think(int from, int to) throws InterruptedException {
        Thread.sleep(ThreadLocalRandom.current().nextLong(from, to));
    }

    static List<String> all(String json, String pattern) {
        return Pattern.compile(pattern).matcher(json).results().map(r -> r.group(1)).toList();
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
}
