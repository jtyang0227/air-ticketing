package study.air.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.sale.Sale;
import study.air.sale.SaleService;

/** 직원이 특가를 열고 닫는다. 좌석을 옮긴 뒤에도 정원이 맞는지는 AirTest가 시험마다 끝에 확인한다. */
class SalePlanTest extends AirTest {
    @Autowired SalePlan plans;
    @Autowired SeatControl control;
    @Autowired SaleService sales;
    @Autowired PnrService pnrs;
    private LocalDateTime opens;
    private long morning;
    private long noon;

    @BeforeEach
    void twoFlights() {
        opens = LocalDateTime.now(clock).withNano(0).plusMinutes(10);
        morning = plane("ZX101", 9);
        noon = plane("ZX105", 12);
        sales.forgetSeats();
    }

    @Test
    void 특가로_팔_좌석은_같은_비행기의_다른_등급에서_옮겨_온다() {
        long sale = plans.open(wish(5, 19_900, morning, noon));

        for (long flight : List.of(morning, noon)) {
            FlightSheet sheet = control.sheet(flight);
            assertThat(sheet.classes().stream().mapToInt(FlightSheet.Line::capacity).sum()).isEqualTo(10);
            assertThat(sheet.classes()).extracting(FlightSheet.Line::bookingClass, FlightSheet.Line::left).containsExactly(tuple("Y", 2), tuple("M", 3), tuple("K", 5));
            assertThat(sheet.classes().getLast().amount()).isEqualTo(19_900);
        }
        assertThat(sales.notClosed()).extracting(Sale::name).containsExactly("새해 특가");
        assertCode("SALE_NOT_OPEN", () -> sales.book(request(List.of(seg(morning, "K")), adult()), null));
        clock.forward(Duration.ofMinutes(11));
        assertCode("LINE_REQUIRED", () -> sales.book(request(List.of(seg(morning, "K")), adult()), null));
        assertThat(sales.book(request(List.of(seg(morning, "K")), adult()), sales.enter(sale).token()).total()).isEqualTo(19_900 + 12_700);
        assertThat(plans.list()).singleElement().satisfies(row -> assertThat(List.of(row.flights(), row.sold(), row.left())).containsExactly(2, 1, 9));
    }

    @Test
    void 일반_좌석이_모자라면_할인_좌석까지_쓰고_이미_많으면_남는_만큼_돌려놓는다() {
        pnrs.book(request(List.of(seg(morning, "Y")), adult(), adult(), adult(), adult()));   // 일반석은 한 석만 남는다
        plans.open(wish(4, 19_900, morning));
        assertThat(control.sheet(morning).classes()).extracting(FlightSheet.Line::left).containsExactly(0, 2, 4);

        control.change(noon, plan(6, 3, 1), plan(1, 3, 6));
        plans.open(wish(4, 19_900, noon));
        assertThat(control.sheet(noon).classes()).extracting(FlightSheet.Line::left).containsExactly(3, 3, 4);
    }

    @Test
    void 고른_편_가운데_하나라도_안_되면_아무것도_열지_않는다() {
        plans.open(wish(3, 19_900, noon));
        List<FlightSheet.Line> before = control.sheet(morning).classes();

        assertCode("ALREADY_ON_SALE", () -> plans.open(wish(3, 19_900, morning, noon)));
        long small = flight("ZX107", day.atTime(15, 0), "Y", 2);
        flights.addInventory(small, "K", 1, 29_700);
        assertCode("NOT_ENOUGH_SEATS", () -> plans.open(wish(4, 19_900, morning, small)));
        long plain = flight("ZX109", day.atTime(18, 0), "Y", 9);
        assertCode("NO_SALE_CLASS", () -> plans.open(wish(3, 19_900, morning, plain)));
        long soon = plane("ZX111", opens.plusHours(2).minusMinutes(1));
        assertCode("SALE_TOO_LATE", () -> plans.open(wish(3, 19_900, morning, soon)));

        assertThat(control.sheet(morning).classes()).isEqualTo(before);
        assertThat(count("sale")).isEqualTo(1);
    }

    @Test
    void 여는_시각과_닫는_시각과_값을_확인한다() {
        LocalDateTime now = LocalDateTime.now(clock);
        assertCode("SALE_PERIOD", () -> plans.open(new SalePlan.Wish("지난 특가", now.minusSeconds(1), now.plusHours(1), 10, 3, 19_900, List.of(morning))));
        assertCode("SALE_PERIOD", () -> plans.open(new SalePlan.Wish("거꾸로", opens, opens, 10, 3, 19_900, List.of(morning))));
        assertCode("AMOUNT", () -> plans.open(wish(3, 19_990, morning)));
        assertCode("FLIGHT_NOT_FOUND", () -> plans.open(wish(3, 19_900, morning, -1L)));
    }

    @Test
    void 닫으면_남은_좌석이_일반_등급으로_돌아가고_기다리던_손님이_먼저_받는다() {
        long sale = plans.open(wish(5, 19_900, morning));
        pnrs.book(request(List.of(seg(morning, "Y")), adult(), adult()));
        Pnr waiting = pnrs.book(new BookingRequest(List.of(seg(morning, "Y")), List.of(adult(), adult()), "010-0000-0000", null, true));
        clock.forward(Duration.ofMinutes(11));
        sales.book(request(List.of(seg(morning, "K")), adult()), sales.enter(sale).token());

        plans.close(sale);

        assertThat(pnrs.retrieve(waiting.locator(), "HONG").status()).isEqualTo(Pnr.Status.HELD);
        assertThat(control.sheet(morning).classes()).extracting(FlightSheet.Line::capacity, FlightSheet.Line::left).containsExactly(tuple(6, 2), tuple(3, 3), tuple(1, 0));
        assertCode("SALE_CLOSED", () -> plans.close(sale));
        assertThat(sales.notClosed()).isEmpty();
        assertThat(plans.list()).singleElement().satisfies(row -> assertThat(List.of(row.sold(), row.left())).containsExactly(1, 0));
    }

    @Test
    void 열기_전에_닫으면_없던_일이_된다() {
        long sale = plans.open(wish(5, 19_900, morning));
        plans.close(sale);

        assertThat(plans.list()).isEmpty();
        assertThat(control.sheet(morning).classes()).extracting(FlightSheet.Line::left).containsExactly(7, 3, 0);
        assertCode("SALE_NOT_FOUND", () -> plans.close(sale));
    }

    @Test
    void 다른_서버가_방금_연_특가도_줄을_서야_산다() {
        assertThat(sales.notClosed()).isEmpty();   // 이 서버는 특가가 없다고 10초 동안 기억한다
        LocalDateTime now = LocalDateTime.now(clock);
        sales.create("다른 서버의 특가", now.minusSeconds(1), now.plusHours(1), 10, "K", List.of(morning));

        assertCode("LINE_REQUIRED", () -> sales.book(request(List.of(seg(morning, "K")), adult()), null));
        assertThat(sales.book(request(List.of(seg(noon, "K")), adult()), null).status()).isEqualTo(Pnr.Status.HELD);
    }

    @Test
    void 같은_편에_특가를_동시에_열어도_하나만_열린다() throws Exception {
        List<String> outcome = together(6, i -> plans.open(i % 2 == 0 ? wish(3, 19_900, morning, noon) : wish(3, 19_900, noon, morning)));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(1);
        assertThat(outcome).filteredOn(code -> !code.equals("OK")).containsOnly("ALREADY_ON_SALE");
        assertThat(control.sheet(noon).classes()).extracting(FlightSheet.Line::left).containsExactly(4, 3, 3);
    }

    @Test
    void 특가를_걸_편을_고를_때는_남은_좌석과_이미_걸린_특가를_함께_본다() {
        plans.open(wish(3, 19_900, noon));
        pnrs.book(request(List.of(seg(morning, "Y")), adult(), adult()));

        assertThat(plans.candidates("GMP", "CJU", day, day)).extracting(SalePlan.Candidate::flightNo, SalePlan.Candidate::left, SalePlan.Candidate::onSale)
                .containsExactly(tuple("ZX101", 8, null), tuple("ZX105", 10, "새해 특가"));
        assertThat(plans.candidates("GMP", "CJU", day.plusDays(1), day.plusDays(3))).isEmpty();
    }

    private SalePlan.Wish wish(int seats, long amount, Long... flightIds) {
        return new SalePlan.Wish("새해 특가", opens, opens.plusHours(1), 10, seats, amount, List.of(flightIds));
    }

    private long plane(String no, int hour) {
        return plane(no, day.atTime(hour, 0));
    }

    /** 열 석짜리 비행기. 일반 6, 할인 3, 특가 1. */
    private long plane(String no, LocalDateTime departure) {
        long id = flight(no, departure, "Y", 6);
        flights.addInventory(id, "M", 3, 62_000);
        flights.addInventory(id, "K", 1, 29_700);
        return id;
    }

    private static List<SeatControl.Plan> plan(int y, int m, int k) {
        return List.of(new SeatControl.Plan("Y", y, 89_000), new SeatControl.Plan("M", m, 62_000), new SeatControl.Plan("K", k, 29_700));
    }
}
