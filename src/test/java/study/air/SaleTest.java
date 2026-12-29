package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import study.air.common.BookingException;
import study.air.pnr.PnrService;
import study.air.pnr.Pnr;
import study.air.sale.Place;
import study.air.sale.Sale;
import study.air.sale.SaleProperties;
import study.air.sale.SaleService;
import study.air.sale.WaitingLine;

class SaleTest extends AirTest {
    @Autowired SaleService sales;
    @Autowired PnrService pnrs;
    @Autowired StringRedisTemplate redis;

    @Test
    void 열리기_전에는_줄도_설_수_없고_예약도_할_수_없다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, 60, 10);

        assertCode("SALE_NOT_OPEN", () -> sales.enter(sale));
        assertCode("SALE_NOT_OPEN", () -> sales.book(request(List.of(seg(flight, "K")), adult()), null));
    }

    @Test
    void 정한_인원만_들어가고_한_명이_예약을_마치면_다음_사람이_들어간다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 2);
        List<Place> line = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            line.add(sales.enter(sale));
        }
        assertThat(line).extracting(Place::status).containsExactly(Place.Status.READY, Place.Status.READY,
                Place.Status.WAITING, Place.Status.WAITING, Place.Status.WAITING);
        assertThat(line.subList(2, 5)).extracting(Place::ahead).containsExactly(0L, 1L, 2L);

        // 넷째가 먼저 물어봐도 셋째의 차례를 빼앗지 못한다.
        sales.book(request(List.of(seg(flight, "K")), adult()), line.get(0).token());
        assertThat(sales.look(sale, line.get(3).token()).status()).isEqualTo(Place.Status.WAITING);
        assertThat(sales.look(sale, line.get(2).token()).status()).isEqualTo(Place.Status.READY);
        assertThat(sales.look(sale, line.get(3).token()).ahead()).isZero();
    }

    @Test
    void 차례가_되지_않은_표로는_특가를_예약할_수_없지만_일반_등급은_줄_없이_예약한다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        flights.addInventory(flight, "Y", 10, 89_000);
        long sale = sale(flight, -1, 1);
        Place first = sales.enter(sale);
        Place second = sales.enter(sale);

        assertCode("LINE_REQUIRED", () -> sales.book(request(List.of(seg(flight, "K")), adult()), null));
        assertCode("LINE_REQUIRED", () -> sales.book(request(List.of(seg(flight, "K")), adult()), second.token()));
        assertThat(sales.book(request(List.of(seg(flight, "Y")), adult()), null).status()).isEqualTo(Pnr.Status.HELD);
        assertThat(sales.book(request(List.of(seg(flight, "K")), adult()), first.token()).status()).isEqualTo(Pnr.Status.HELD);
    }

    @Test
    void 표_한_장으로는_동시에_눌러도_한_번만_예약된다() throws Exception {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        String token = sales.enter(sale(flight, -1, 5)).token();

        List<String> results = together(10, i -> sales.book(request(List.of(seg(flight, "K")), adult()), token));

        assertThat(results).filteredOn("OK"::equals).hasSize(1);
        assertThat(flights.available(flight, "K")).isEqualTo(3);
    }

    @Test
    void 매진된_특가는_줄을_세우지_않고_바로_알린다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 0);

        assertThat(sales.enter(sale(flight, -1, 5)).status()).isEqualTo(Place.Status.SOLD_OUT);
    }

    @Test
    void 창을_닫고_떠난_사람은_줄에서_빠지고_시간을_넘긴_사람은_나간다() throws Exception {
        WaitingLine line = new WaitingLine(redis, new SaleProperties(true, Duration.ofMillis(400), Duration.ofMillis(300)));
        Sale sale = new Sale(-System.nanoTime(), "시험", LocalDateTime.now(clock), LocalDateTime.now(clock).plusHours(1), 1);
        String inside = line.enter(sale).token();
        String closedWindow = line.enter(sale).token();
        String patient = line.enter(sale).token();
        assertThat(line.look(sale, patient).ahead()).isEqualTo(1);

        for (int i = 0; i < 5; i++) {
            Thread.sleep(100);
            line.look(sale, patient);
        }

        assertThat(line.look(sale, inside).status()).isEqualTo(Place.Status.GONE);
        assertThat(line.look(sale, closedWindow).status()).isEqualTo(Place.Status.GONE);
        assertThat(line.look(sale, patient).status()).isEqualTo(Place.Status.READY);
    }

    @Test
    void 삼백_명이_몰려도_동시에_들어간_사람은_정원을_넘지_않고_좌석만큼만_팔린다() throws Exception {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 10);
        AtomicInteger inside = new AtomicInteger();
        List<Integer> crowd = Collections.synchronizedList(new ArrayList<>());

        List<String> results = together(300, i -> {
            Place place = sales.enter(sale);
            while (place.status() == Place.Status.WAITING) {
                Thread.sleep(20);
                place = sales.look(sale, place.token());
            }
            if (place.status() != Place.Status.READY) {
                throw BookingException.conflict(place.status().name(), "특가 끝");
            }
            crowd.add(inside.incrementAndGet());
            try {
                sales.book(request(List.of(seg(flight, "K")), adult()), place.token());
            } finally {
                inside.decrementAndGet();
            }
        });

        assertThat(results).filteredOn("OK"::equals).hasSize(4);
        assertThat(crowd).allMatch(n -> n <= 10);
        assertThat(flights.available(flight, "K")).isZero();
        assertThat(count("pnr")).isEqualTo(4);
    }

    private long sale(long flight, int opensInSeconds, int limit) {
        LocalDateTime opens = LocalDateTime.now(clock).plusSeconds(opensInSeconds);
        long id = sales.create("시험 특가", opens, opens.plusMinutes(10), limit, "K", List.of(flight));
        sales.forgetSeats();
        return id;
    }
}
