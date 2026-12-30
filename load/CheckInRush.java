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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 탑승 수속이 몰리는 순간을 만든다. 한 편의 손님이 모두 같은 때에 좌석표를 열고, 비어 보이는 자리 가운데 가장 앞쪽 창가를 누른다.
 * 그 자리를 놓치면 화면이 하는 대로 좌석표를 다시 읽고 다시 고른다. 고를 자리가 없으면 항공사에 맡긴다. 그동안 다른 손님 넷은 항공편을 찾는다. 끝나면 겹친 자리와 빠진 순번이 없는지 확인한다.
 * 실행: java load/CheckInRush.java [편 수] [편마다 손님] [서버 주소]    손님 수를 적지 않거나 비행기보다 크게 적으면 비행기를 가득 채운다.
 * 지금 수속할 수 있고(출발 24시간 전부터 30분 전) 아직 살 수 있는 편을 고른다.
 */
public class CheckInRush {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    static final AtomicInteger LOST = new AtomicInteger();
    static String server;
    static String[] desk;   // 직원의 요청에 붙이는 쿠키와 표

    record Answer(int status, String body) {
    }

    record Guest(long flight, String locator) {
    }

    record Done(long flight, String seat, long ms) {
    }

    /** 비행기의 좌석 배치에서 모양이 같은 줄들. 자리 글자는 왼쪽 창가부터이고 빈칸과 점은 자리가 아니다. */
    static final Pattern ROWS = Pattern.compile("\"first\":(\\d+),\"last\":(\\d+),\"seats\":\"([A-F. ]+)\",\"kind\":\"(\\w+)\"");

    public static void main(String[] a) throws Exception {
        int flights = a.length > 0 ? Integer.parseInt(a[0]) : 1;
        int people = a.length > 1 ? Integer.parseInt(a[1]) : 1000;
        server = a.length > 2 ? a[2] : "http://127.0.0.1:8080";
        desk = enter();
        List<Long> open = open().stream().limit(flights).toList();
        if (open.size() < flights) {
            throw new IllegalStateException("지금 수속할 수 있는 빈 편이 " + open.size() + "편뿐입니다.");
        }
        List<Guest> guests = buy(open, people);
        System.out.printf("%d편에 손님 %,d명이 한 명씩 항공권을 샀습니다. 모두 함께 수속합니다.%n", flights, guests.size());

        ConcurrentLinkedQueue<Long> posts = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Long> searches = new ConcurrentLinkedQueue<>();
        AtomicBoolean rushing = new AtomicBoolean(true);
        CountDownLatch start = new CountDownLatch(1);
        List<Done> all = new ArrayList<>();
        long from;
        long took;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Done>> going = guests.stream().map(g -> pool.submit((Callable<Done>) () -> {
                start.await();
                return checkIn(g, posts);
            })).toList();
            for (int i = 0; i < 4; i++) {
                pool.submit(() -> {
                    while (rushing.get()) {
                        long asked = System.nanoTime();
                        ask("GET", "/api/flights?origin=GMP&destination=CJU&seats=1&date=" + LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(ThreadLocalRandom.current().nextInt(3, 25)), null);
                        searches.add(ms(asked));
                        Thread.sleep(20);
                    }
                    return null;
                });
            }
            Thread.sleep(2000);
            List<Long> calm = List.copyOf(searches);
            searches.clear();
            from = System.nanoTime();
            start.countDown();
            for (var one : going) {
                all.add(one.get());
            }
            took = ms(from);
            rushing.set(false);
            System.out.printf("항공편을 찾는 다른 손님: 몰리기 전 %s%n                      몰리는 동안 %s%n", spread(calm), spread(List.copyOf(searches)));
        }
        System.out.printf("모두 탑승권을 받을 때까지 %,dms. 1초에 %,d명%n", took, guests.size() * 1000L / took);
        System.out.printf("손님 한 명이 기다린 시간: %s%n", spread(all.stream().map(Done::ms).toList()));
        System.out.printf("수속 요청 하나: %,d건, %s%n", posts.size(), spread(List.copyOf(posts)));
        System.out.printf("고른 자리를 다른 손님이 먼저 앉아 다시 고른 횟수: %,d번%n", LOST.get());

        for (long flight : open) {
            String gate = ask("GET", "/api/gates/" + flight, null, desk).body();
            List<String> seats = all(gate, "seatNo");
            List<Integer> sequence = all(gate, "sequenceNo").stream().map(Integer::parseInt).sorted().toList();
            long mine = all.stream().filter(d -> d.flight() == flight).count();
            if (seats.size() != mine || Set.copyOf(seats).size() != mine || !sequence.equals(IntStream.rangeClosed(1, (int) mine).boxed().toList())) {
                System.out.printf("틀림: %d번 편, 수속 %d명, 자리 %d개, 순번 %s%n", flight, mine, new HashSet<>(seats).size(), sequence);
                System.exit(1);
            }
        }
        System.out.println("겹친 자리 0, 빠지거나 겹친 순번 0");
    }

    /** 좌석표를 읽고, 남은 창가 가운데 가장 앞쪽 다섯 자리에서 하나를 고른다. */
    static Done checkIn(Guest guest, ConcurrentLinkedQueue<Long> posts) throws InterruptedException {
        long from = System.nanoTime();
        String path = "/api/pnrs/" + guest.locator() + "/segments/1/";
        while (true) {
            String map = ask("GET", path + "seats?lastName=HONG", null).body();
            List<String> free = free(map);
            String seat = free.isEmpty() ? null : free.get(ThreadLocalRandom.current().nextInt(Math.min(5, free.size())));
            long sent = System.nanoTime();
            Answer answer = ask("POST", path + "check-in", "{\"lastName\":\"HONG\",\"helpsAtExit\":true,\"seats\":[{\"passengerNo\":1,\"seatNo\":%s}]}".formatted(seat == null ? "null" : "\"" + seat + "\""));
            posts.add(ms(sent));
            if (answer.status() == 200) {
                return new Done(guest.flight(), seat, ms(from));
            }
            if (!answer.body().contains("SEAT_TAKEN")) {
                throw new IllegalStateException(answer.toString());
            }
            LOST.incrementAndGet();
        }
    }

    /** 고를 수 있는 자리. 창가, 통로, 가운데, 비상구 옆의 차례이고 같은 종류에서는 앞자리부터다. 넓은 자리는 미리 산 손님의 것이라 뺀다. */
    static List<String> free(String map) {
        Set<String> taken = new HashSet<>(Pattern.compile("\"(\\d+[A-F])\"").matcher(map).results().map(r -> r.group(1)).toList());
        List<List<String>> wanted = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Matcher m = ROWS.matcher(map); m.find(); ) {
            for (int row = Integer.parseInt(m.group(1)); row <= Integer.parseInt(m.group(2)); row++) {
                for (char letter : m.group(3).replaceAll("[ .]", "").toCharArray()) {
                    String seat = row + String.valueOf(letter);
                    if (!m.group(4).equals("WIDE") && !taken.contains(seat)) {
                        wanted.get(m.group(4).equals("EXIT") ? 3 : "AF".indexOf(letter) >= 0 ? 0 : "CD".indexOf(letter) >= 0 ? 1 : 2).add(seat);
                    }
                }
            }
        }
        return wanted.stream().flatMap(List::stream).toList();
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

    /** 지금부터 1시간 10분 뒤와 23시간 뒤 사이에 뜨고 아무도 타지 않은 편. */
    static List<Long> open() throws InterruptedException {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        List<Long> found = new ArrayList<>();
        for (LocalDate day : List.of(now.toLocalDate(), now.toLocalDate().plusDays(1))) {
            Matcher m = Pattern.compile("\\{\"flightId\":[^}]+}").matcher(ask("GET", "/api/operations/" + day, null, desk).body());
            while (m.find()) {
                LocalDateTime leaves = LocalDateTime.parse(text(m.group(), "departureAt"));
                if (text(m.group(), "booked").equals("0") && text(m.group(), "cancelled").equals("false") && leaves.isAfter(now.plusMinutes(70)) && leaves.isBefore(now.plusHours(23))) {
                    found.add(Long.parseLong(text(m.group(), "flightId")));
                }
            }
        }
        return found;
    }

    /** 팔 좌석마다 등급을 한 글자씩 늘어놓는다. */
    static String classes(long flight) throws InterruptedException {
        String sheet = ask("GET", "/api/desk/flights/" + flight, null, desk).body();
        return Pattern.compile("\"bookingClass\":\"(\\w)\"[^}]*\"left\":(\\d+)").matcher(sheet).results().map(r -> r.group(1).repeat(Integer.parseInt(r.group(2)))).collect(Collectors.joining());
    }

    static List<Guest> buy(List<Long> flights, int people) throws Exception {
        Semaphore room = new Semaphore(16);
        List<Future<Guest>> buying = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (long flight : flights) {
                String classes = classes(flight);
                for (int i = 0; i < Math.min(people, classes.length()); i++) {
                    String one = classes.substring(i, i + 1);
                    buying.add(pool.submit(() -> {
                        room.acquire();
                        try {
                            Answer held = ask("POST", "/api/pnrs", ("{\"segments\":[{\"flightId\":%d,\"bookingClass\":\"%s\"}],\"passengers\":[{\"type\":\"ADULT\",\"lastName\":\"HONG\","
                                    + "\"firstName\":\"GILDONG\"}],\"contactPhone\":\"010-0000-0000\"}").formatted(flight, one), "Idempotency-Key", UUID.randomUUID().toString());
                            String locator = text(held.body(), "locator");
                            Answer paid = ask("POST", "/api/pnrs/" + locator + "/payment", "{\"lastName\":\"HONG\",\"total\":%s,\"cardToken\":\"practice-card-1111\"}"
                                    .formatted(text(held.body(), "total")), "Idempotency-Key", UUID.randomUUID().toString());
                            if (!paid.body().contains("\"status\":\"TICKETED\"")) {
                                throw new IllegalStateException("결제하지 못함: " + paid);
                            }
                            return new Guest(flight, locator);
                        } finally {
                            room.release();
                        }
                    }));
                }
            }
        }
        List<Guest> guests = new ArrayList<>();
        for (var one : buying) {
            guests.add(one.get());
        }
        return guests;
    }

    static Answer ask(String method, String path, String body, String... headers) throws InterruptedException {
        var b = HttpRequest.newBuilder(URI.create(server + path)).timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            b.headers(headers);
        }
        try {
            var r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(r.statusCode(), r.body());
        } catch (IOException e) {
            throw new IllegalStateException("서버가 답하지 않습니다: " + path, e);
        }
    }

    static long ms(long from) {
        return (System.nanoTime() - from) / 1_000_000;
    }

    static String spread(List<Long> times) {
        List<Long> sorted = times.stream().sorted().toList();
        return "가운데 값 %,dms, 100명 가운데 95명은 %,dms 안, 가장 길게 %,dms".formatted(sorted.get(sorted.size() / 2), sorted.get(sorted.size() * 95 / 100), sorted.getLast());
    }

    static List<String> all(String json, String name) {
        return Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json).results().map(r -> r.group(1)).toList();
    }

    static String text(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException(name + " 없음: " + json);
        }
        return m.group(1);
    }
}
