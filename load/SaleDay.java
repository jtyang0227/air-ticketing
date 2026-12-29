import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * 특가가 열리는 순간을 흉내 낸다. 여러 명이 같은 편의 K 등급(4석)을 한꺼번에 예약한다.
 * 실행: java load/SaleDay.java [인원] [날짜 yyyy-MM-dd]
 */
public class SaleDay {
    static final String API = "http://127.0.0.1:8080/api";

    record Result(int status, double ms) {
    }

    public static void main(String[] a) throws Exception {
        int people = a.length > 0 ? Integer.parseInt(a[0]) : 1000;
        String date = a.length > 1 ? a[1] : java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).plusDays(7).toString();
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(java.time.Duration.ofSeconds(30)).build();
        String list = http.send(HttpRequest.newBuilder(URI.create(API + "/flights?origin=GMP&destination=CJU&date=" + date)).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        Matcher m = Pattern.compile("\"flightId\":(\\d+)(?:(?!flightId).)*?\"bookingClass\":\"K\",\"bookableSeats\":(\\d+)").matcher(list);
        if (!m.find()) {
            System.out.println(date + "에 K 등급이 남은 편이 없습니다. 다른 날짜로 실행하세요.");
            return;
        }
        String body = """
                {"segments":[{"flightId":%s,"bookingClass":"K"}],"passengers":[{"type":"ADULT","lastName":"HONG","firstName":"GILDONG"}],"contactPhone":"010-0000-0000"}"""
                .formatted(m.group(1));
        CountDownLatch open = new CountDownLatch(1);
        List<Future<Result>> all = new ArrayList<>();
        long began;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < people; i++) {
                all.add(pool.submit(() -> {
                    open.await();
                    long t = System.nanoTime();
                    int status;
                    try {
                        status = http.send(HttpRequest.newBuilder(URI.create(API + "/pnrs")).header("Content-Type", "application/json")
                                .timeout(java.time.Duration.ofSeconds(60)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.discarding()).statusCode();
                    } catch (java.io.IOException e) {
                        status = -1;
                    }
                    return new Result(status, (System.nanoTime() - t) / 1e6);
                }));
            }
            began = System.nanoTime();
            open.countDown();
        }
        double total = (System.nanoTime() - began) / 1e9;
        Map<Integer, Integer> byStatus = new TreeMap<>();
        List<Double> ms = new ArrayList<>();
        for (Future<Result> f : all) {
            byStatus.merge(f.get().status(), 1, Integer::sum);
            ms.add(f.get().ms());
        }
        Collections.sort(ms);
        System.out.printf("남은 %s석에 %d명 | 201 성공 %d, 409 매진 %d, 그 밖 %s | 중간 %.0fms, 느린 쪽 5%% %.0fms, 전체 %.2f초%n",
                m.group(2), people, byStatus.getOrDefault(201, 0), byStatus.getOrDefault(409, 0),
                byStatus.entrySet().stream().filter(e -> e.getKey() != 201 && e.getKey() != 409).toList(),
                ms.get(people / 2), ms.get((int) (people * 0.95)), total);
    }
}
