package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import study.air.common.BookingException;
import study.air.common.FlightLine;
import study.air.pnr.BookingRequest;
import study.air.pnr.PnrService;
import study.air.pnr.Pnr;
import study.air.sale.Place;
import study.air.sale.Sale;
import study.air.sale.SaleMapper;
import study.air.sale.SaleProperties;
import study.air.sale.SaleSeats;
import study.air.sale.SaleService;
import study.air.sale.WaitingLine;

class SaleTest extends AirTest {
    @Autowired SaleService sales;
    @Autowired SaleMapper saleRows;
    @Autowired SaleSeats saleSeats;
    @Autowired SaleProperties settings;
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
    void 다른_특가와_묶어서_그쪽_줄을_건너뛸_수_없다() {
        long out = flight("ZX901", day.atTime(9, 0), "K", 4);
        long next = flight("ZX902", day.plusDays(1).atTime(9, 0), "K", 4);
        String token = sales.enter(sale(out, -1, 5)).token();
        sale(next, 60, 5);

        assertCode("ONE_SALE", () -> sales.book(request(List.of(seg(out, "K"), seg(next, "K")), adult()), token));
        assertThat(sales.book(request(List.of(seg(out, "K")), adult()), token).status()).isEqualTo(Pnr.Status.HELD);
    }

    @Test
    void 특가가_끝나고_남은_좌석은_줄_없이_예약한다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 5);
        clock.forward(Duration.ofMinutes(10));

        assertCode("SALE_CLOSED", () -> sales.enter(sale));
        assertThat(sales.book(request(List.of(seg(flight, "K")), adult()), null).status()).isEqualTo(Pnr.Status.HELD);
    }

    @Test
    void 예약을_마친_순간_Redis가_끊겨도_예약한_손님은_예약번호를_받는다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 5);
        LettuceConnectionFactory nowhere = new LettuceConnectionFactory("127.0.0.1", 1);
        nowhere.afterPropertiesSet();
        WaitingLine cut = new WaitingLine(new StringRedisTemplate(nowhere), settings);
        SaleService service = new SaleService(saleRows, saleSeats, new WaitingLine(redis, settings) {
            @Override
            public void endBooking(long saleId, String token, boolean booked) {
                cut.endBooking(saleId, token, booked);
            }
        }, settings, pnrs, new FlightLine(), clock);

        Pnr pnr = service.book(request(List.of(seg(flight, "K")), adult()), service.enter(sale).token());
        assertThat(pnrs.retrieve(pnr.locator(), "Hong").status()).isEqualTo(Pnr.Status.HELD);
        assertCode("LINE_DOWN", () -> cut.startBooking(sale, "표", null));
        nowhere.destroy();
    }

    @Test
    void 표_한_장으로는_동시에_눌러도_한_번만_예약된다() throws Exception {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 40);
        long sale = sale(flight, -1, 50);

        // 한 번이 예약을 마치는 순간에 다른 한 번이 겹쳐야 잘못이 드러나므로 여러 번 해 본다
        for (int left = 39; left >= 10; left--) {
            String token = sales.enter(sale).token();
            List<String> results = together(10, i -> sales.book(request(List.of(seg(flight, "K")), adult()), token));

            assertThat(results).filteredOn("OK"::equals).hasSize(1);
            assertThat(flights.available(flight, "K")).isEqualTo(left);
        }
    }

    @Test
    void 답을_받지_못해_같은_키로_다시_보내면_처음_예약을_돌려준다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 1);
        long sale = sale(flight, -1, 5);
        String token = sales.enter(sale).token();
        BookingRequest mine = request(List.of(seg(flight, "K")), adult());
        String locator = sales.book(mine, token, "key-00000001").locator();

        assertThat(sales.book(mine, token, "key-00000001").locator()).as("마지막 좌석을 잡고 답만 잃은 손님에게 매진이라고 하지 않는다").isEqualTo(locator);
        BookingRequest someone = new BookingRequest(mine.segments(), mine.passengers(), "010-9999-9999", null, null);
        assertCode("KEY_REUSED", () -> sales.book(someone, token, "key-00000001"));
    }

    @Test
    void 같은_키가_한꺼번에_와도_예약은_하나다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 1);
        BookingRequest mine = request(List.of(seg(flight, "Y")), adult());

        assertThat(together(10, i -> sales.book(mine, null, "key-00000001"))).containsOnly("OK");
        assertThat(count("pnr")).isEqualTo(1);
        assertThat(flights.available(flight, "Y")).isZero();
    }

    @Test
    void 예약하던_서버가_꺼져도_같은_키로_바로_이어서_예약한다() {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 5);
        String token = sales.enter(sale).token();
        BookingRequest mine = request(List.of(seg(flight, "K")), adult());
        new WaitingLine(redis, settings).startBooking(sale, token, "key-00000001");   // 여기까지 하고 서버가 꺼졌다

        assertCode("LINE_REQUIRED", () -> sales.book(mine, token, "key-00000002"));
        assertThat(sales.book(mine, token, "key-00000001").status()).isEqualTo(Pnr.Status.HELD);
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
    void 들어온_뒤에_창을_닫은_사람의_자리도_다음_사람에게_간다() throws Exception {
        WaitingLine line = new WaitingLine(redis, new SaleProperties(true, Duration.ofMinutes(5), Duration.ofMillis(600)));
        Sale sale = new Sale(-System.nanoTime(), "시험", LocalDateTime.now(clock), LocalDateTime.now(clock).plusHours(1), 2);
        String closedWindow = line.enter(sale).token();
        String typing = line.enter(sale).token();
        String next = line.enter(sale).token();

        for (int i = 0; i < 16; i++) {
            Thread.sleep(50);
            line.look(sale, typing);
            line.look(sale, next);
        }

        assertThat(line.look(sale, next).status()).isEqualTo(Place.Status.READY);
        assertThat(line.look(sale, typing).status()).as("화면을 열어 둔 사람은 그대로 있다").isEqualTo(Place.Status.READY);
        assertThat(line.look(sale, closedWindow).status()).isEqualTo(Place.Status.GONE);
    }

    @Test
    void 서버가_모두_꺼졌다_켜져도_줄은_그대로다() throws Exception {
        WaitingLine line = new WaitingLine(redis, new SaleProperties(true, Duration.ofMinutes(5), Duration.ofMillis(300)));
        Sale sale = new Sale(-System.nanoTime(), "시험", LocalDateTime.now(clock), LocalDateTime.now(clock).plusHours(1), 1);
        String inside = line.enter(sale).token();
        String second = line.enter(sale).token();
        String third = line.enter(sale).token();

        Thread.sleep(500);   // 떠난 것으로 보는 시간보다 오래 아무도 물을 수 없었다

        assertThat(line.look(sale, third).ahead()).as("먼저 돌아온 사람이 앞사람을 밀어내지 않는다").isEqualTo(1);
        assertThat(line.look(sale, second).ahead()).isZero();
        assertThat(line.look(sale, inside).status()).isEqualTo(Place.Status.READY);
    }

    @Test
    void 삼백_명이_몰려도_동시에_들어간_사람은_정원을_넘지_않고_좌석만큼만_팔린다() throws Exception {
        long flight = flight("ZX901", day.atTime(9, 0), "K", 4);
        long sale = sale(flight, -1, 10);
        List<Long> inside = Collections.synchronizedList(new ArrayList<>());

        List<String> results = together(300, i -> {
            Place place = sales.enter(sale);
            while (place.status() == Place.Status.WAITING) {
                Thread.sleep(20);
                place = sales.look(sale, place.token());
            }
            if (place.status() != Place.Status.READY) {
                throw BookingException.conflict(place.status().name(), "특가 끝");
            }
            // 들어온 사람은 대기열에 물어 센다. 여기서 따로 세면 예약을 마친 사람을 늦게 빼서 한 명 많아 보일 때가 있다.
            inside.add(redis.opsForZSet().zCard("sale:{" + sale + "}:inside"));
            sales.book(request(List.of(seg(flight, "K")), adult()), place.token());
        });

        assertThat(results).filteredOn("OK"::equals).hasSize(4);
        assertThat(inside).allMatch(n -> n <= 10);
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
