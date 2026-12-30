import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 하루의 편을 한꺼번에 결항시키고, 탈 손님이 모두 다른 편으로 이어지고 문자까지 나가는 데 얼마나 걸리는지 본다.
 * 결항을 알리는 동안에도 그 편을 사려는 손님이 계속 온다. 끝나면 빠뜨리거나 두 번 처리한 예약이 없는지 하나씩 확인한다.
 * 실행: java load/Storm.java [편마다 좌석] [다음 날 이미 찬 좌석] [서버 주소] [공항] [날짜] [직원]
 * 공항과 날짜를 적으면 그날 그 공항에서 뜨고 내리는 편만 결항시킨다. 적지 않으면 아무도 타지 않은 날을 찾아 여덟 편을 모두 결항시킨다.
 * 직원 수를 적으면 그만큼의 사람이 운항 화면을 켜 두고 1초마다 다시 읽는다.
 * 알린 지 3분이 지나도 끝나지 않으면 몇 건이 남았는지만 적고 그만둔다.
 */
public class Storm {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static String server;
    static String airport;
    static String[] desk;   // 직원의 요청에 붙이는 쿠키와 표

    record Answer(int status, String body) {
    }

    record Flight(long id, String no, String from, String to, boolean cancelled, int booked, int remaining) {
    }

    record Trip(String locator, List<Long> flights) {
    }

    public static void main(String[] a) throws Exception {
        int seats = a.length > 0 ? Integer.parseInt(a[0]) : 85;
        int taken = a.length > 1 ? Integer.parseInt(a[1]) : 40;
        server = a.length > 2 ? a[2] : "http://127.0.0.1:8080";
        airport = a.length > 3 ? a[3] : "";
        desk = enter();
        LocalDate day = a.length > 4 ? LocalDate.parse(a[4]) : LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(2);
        while (a.length < 5 && (!untouched(day) || !untouched(day.plusDays(1)))) {
            day = day.plusDays(1);
        }
        LocalDate stormy = day;
        int staff = a.length > 5 ? Integer.parseInt(a[5]) : 0;
        List<Flight> storm = flights(day);

        fill(flights(day.plusDays(1)), taken);
        Queue<Trip> trips = fill(storm, seats);
        System.out.printf("%s %d편에 예약 %,d건, %,d명이 항공권을 가지고 있습니다.%n", day, storm.size(), trips.size(), flights(day).stream().mapToInt(Flight::booked).sum());

        // 결항을 알리기 1초 전부터 끝날 때까지 그 편을 사려는 손님이 계속 온다.
        Map<Long, Long> closed = new ConcurrentHashMap<>();
        AtomicBoolean over = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger();
        AtomicInteger soldAfter = new AtomicInteger();
        Queue<Long> screens = new ConcurrentLinkedQueue<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 10; i++) {
                pool.submit(() -> {
                    while (!over.get()) {
                        Flight flight = storm.get(ThreadLocalRandom.current().nextInt(storm.size()));
                        long began = System.nanoTime();
                        Answer held = send("POST", "/api/pnrs", booking(List.of(flight.id()), "Y", 1));
                        asked.incrementAndGet();
                        if (held.status() == 201) {
                            trips.add(new Trip(text(held.body(), "locator"), List.of(flight.id())));
                            if (began > closed.getOrDefault(flight.id(), Long.MAX_VALUE)) {
                                soldAfter.incrementAndGet();
                            }
                        }
                        Thread.sleep(20);
                    }
                    return null;
                });
            }
            for (int i = 0; i < staff; i++) {
                pool.submit(() -> {
                    while (!over.get()) {
                        long began = System.nanoTime();
                        ask("GET", "/api/operations/" + stormy, null, desk);
                        screens.add((System.nanoTime() - began) / 1_000_000);
                        Thread.sleep(1000);
                    }
                    return null;
                });
            }
            Thread.sleep(1000);
            System.out.println("모두 결항으로 알립니다.");
            LocalDateTime announced = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
            long began = System.nanoTime();
            List<Future<Long>> answers = new ArrayList<>();
            for (Flight f : storm) {
                answers.add(pool.submit(() -> {
                    long sent = System.nanoTime();
                    ask("POST", "/api/operations/flights/" + f.id() + "/cancel", "{\"reason\":\"WEATHER\"}", desk);
                    closed.put(f.id(), System.nanoTime());
                    return System.nanoTime() - sent;
                }));
            }
            long slowest = 0;
            for (var answer : answers) {
                slowest = Math.max(slowest, answer.get());
            }
            int remaining = remaining(day);
            while (remaining > 0 && System.nanoTime() - began < 180e9) {
                Thread.sleep(storm.size() < 20 ? 100 : 500);
                remaining = remaining(day);
            }
            double handled = (System.nanoTime() - began) / 1e9;
            Thread.sleep(500);
            over.set(true);
            System.out.printf("  판매 닫기  가장 늦은 답이 %.2f초. 답이 온 뒤에 팔린 좌석 %d석 (그동안 사려던 요청 %d건)%n", slowest / 1e9, soldAfter.get(), asked.get());
            System.out.printf(remaining == 0 ? "  예약 처리  %.1f초 만에 모두 끝남%n" : "  예약 처리  %.1f초가 지나도 %,d건이 남아 그만 기다림%n", handled, remaining);
            if (staff > 0) {
                List<Long> took = screens.stream().sorted().toList();
                System.out.printf("  직원 화면  %d명이 %,d번 읽었고 가운데 값 %,dms, 가장 오래 걸린 것 %,dms%n", staff, took.size(), took.get(took.size() / 2), took.getLast());
            }
            if (remaining > 0) {
                return;
            }
            check(trips, storm, announced);
        }
        List<Flight> next = flights(day.plusDays(1));
        System.out.printf("  다음 날    편마다 잡힌 좌석 %s%n", next.stream().map(Flight::booked).toList());
    }

    static int remaining(LocalDate day) throws InterruptedException {
        return flights(day).stream().mapToInt(Flight::remaining).sum();
    }

    /** 예약을 하나씩 열어, 결항한 편마다 소식이 꼭 하나씩 있고 문자까지 나갔는지 본다. */
    static void check(Queue<Trip> trips, List<Flight> storm, LocalDateTime announced) throws Exception {
        Map<String, Integer> outcomes = new TreeMap<>();
        int missing = 0;
        int twice = 0;
        LocalDateTime last = announced;
        for (Trip trip : trips) {
            Answer pnr = ask("GET", "/api/pnrs/" + trip.locator() + "?lastName=HONG", null);
            for (int i = 0; i < 300 && pnr.body().contains("\"toldAt\":null"); i++) {
                Thread.sleep(200);
                pnr = ask("GET", "/api/pnrs/" + trip.locator() + "?lastName=HONG", null);
            }
            List<String> news = Pattern.compile("\"kind\":\"CANCEL\"[^}]+}").matcher(pnr.body()).results().map(r -> r.group()).toList();
            List<String> about = news.stream().map(n -> text(n, "flightNo") + " " + text(n, "departureAt")).toList();
            boolean all = storm.stream().filter(f -> trip.flights().contains(f.id())).allMatch(f -> about.stream().anyMatch(n -> n.startsWith(f.no() + " ")));
            missing += all ? 0 : 1;
            twice += about.size() == about.stream().distinct().count() ? 0 : 1;
            for (String n : news) {
                outcomes.merge(Map.of("MOVED", "다른 편으로 옮김", "CHOICE", "손님이 고름", "CLOSED", "결제 전이라 닫음").get(text(n, "outcome")), 1, Integer::sum);
                LocalDateTime told = LocalDateTime.parse(text(n, "toldAt"));
                last = last.isBefore(told) ? told : last;
            }
        }
        System.out.printf("  문자       %.1f초 만에 모두 보냄%n", Duration.between(announced, last).toMillis() / 1000.0);
        System.out.printf("  소식마다   %s%n", outcomes);
        System.out.printf("  빠뜨린 예약 %d건, 같은 결항을 두 번 처리한 예약 %d건%n", missing, twice);
    }

    /** 편마다 한 명에서 네 명씩 항공권을 산다. 김포에서 제주로 가는 첫 편은 다섯에 하나가 그날 마지막 편으로 돌아온다. 모두 끝나면 산 예약을 돌려준다. */
    static Queue<Trip> fill(List<Flight> flights, int seats) throws Exception {
        Queue<Trip> trips = new ConcurrentLinkedQueue<>();
        Semaphore room = new Semaphore(20);
        List<Future<?>> buying = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int f = 0; f < flights.size(); f++) {
                Flight flight = flights.get(f);
                boolean first = flight == flights.stream().filter(x -> x.from().equals("GMP") && x.to().equals("CJU")).findFirst().orElseThrow();
                Flight back = first ? flights.stream().filter(x -> x.from().equals("CJU") && x.to().equals("GMP")).reduce((x, y) -> y).orElseThrow() : null;
                for (int left = seats; left > 0; ) {
                    int party = Math.min(left, ThreadLocalRandom.current().nextInt(1, 5));
                    left -= party;
                    boolean round = back != null && ThreadLocalRandom.current().nextInt(5) == 0;
                    buying.add(pool.submit((Callable<Void>) () -> {
                        room.acquire();
                        try {
                            Trip trip = buy(round ? List.of(flight.id(), back.id()) : List.of(flight.id()), party);
                            if (trip != null) {
                                trips.add(trip);
                            }
                        } finally {
                            room.release();
                        }
                        return null;
                    }));
                }
            }
            for (var b : buying) {
                b.get();
            }
        }
        return trips;
    }

    static Trip buy(List<Long> flights, int party) throws InterruptedException {
        for (String bookingClass : ThreadLocalRandom.current().nextInt(3) == 0 ? List.of("M", "Y") : List.of("Y", "M")) {
            Answer held = ask("POST", "/api/pnrs", booking(flights, bookingClass, party), "Idempotency-Key", UUID.randomUUID().toString());
            if (held.status() == 201) {
                String locator = text(held.body(), "locator");
                Answer paid = ask("POST", "/api/pnrs/" + locator + "/payment", "{\"lastName\":\"HONG\",\"total\":%s,\"cardToken\":\"practice-card-1111\"}".formatted(text(held.body(), "total")),
                        "Idempotency-Key", UUID.randomUUID().toString());
                if (!paid.body().contains("\"status\":\"TICKETED\"")) {
                    throw new IllegalStateException("결제하지 못함: " + paid);
                }
                return new Trip(locator, flights);
            }
        }
        return null;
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

    static String booking(List<Long> flights, String bookingClass, int party) {
        String segments = String.join(",", flights.stream().map(f -> "{\"flightId\":%d,\"bookingClass\":\"%s\"}".formatted(f, bookingClass)).toList());
        String people = String.join(",", java.util.Collections.nCopies(party, "{\"type\":\"ADULT\",\"lastName\":\"HONG\",\"firstName\":\"GILDONG\"}"));
        return "{\"segments\":[%s],\"passengers\":[%s],\"contactPhone\":\"010-0000-0000\"}".formatted(segments, people);
    }

    static boolean untouched(LocalDate day) throws InterruptedException {
        List<Flight> flights = flights(day);
        if (flights.isEmpty()) {
            throw new IllegalStateException("아무도 타지 않은 이틀이 남아 있지 않습니다.");
        }
        return flights.size() == 8 && flights.stream().allMatch(f -> !f.cancelled() && f.booked() == 0);
    }

    static List<Flight> flights(LocalDate day) throws InterruptedException {
        String body = ask("GET", "/api/operations/" + day, null, desk).body();
        return Pattern.compile("\\{\"flightId\":[^}]+}").matcher(body).results().map(r -> r.group())
                .map(f -> new Flight(Long.parseLong(text(f, "flightId")), text(f, "flightNo"), text(f, "origin"), text(f, "destination"),
                        text(f, "cancelled").equals("true"), Integer.parseInt(text(f, "booked")), Integer.parseInt(text(f, "remaining"))))
                .filter(f -> airport.isEmpty() || f.from().equals(airport) || f.to().equals(airport)).toList();
    }

    /** 서버가 꺼져 끊기면 같은 요청을 다시 보낸다. */
    static Answer ask(String method, String path, String body, String... headers) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            Answer answer = send(method, path, body, headers);
            if (answer.status() != -1 && (answer.status() < 502 || answer.body().contains("\"code\""))) {
                return answer;
            }
            Thread.sleep(300);
        }
        throw new IllegalStateException("서버가 답하지 않습니다: " + path);
    }

    static Answer send(String method, String path, String body, String... headers) {
        var b = HttpRequest.newBuilder(URI.create(server + path)).timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            b.headers(headers);
        }
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(r.statusCode(), r.body());
        } catch (IOException | InterruptedException e) {
            return new Answer(-1, "");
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
