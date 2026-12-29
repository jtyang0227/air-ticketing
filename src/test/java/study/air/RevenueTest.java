package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.boarding.CheckIn;
import study.air.boarding.Gate;
import study.air.common.WorkQueue;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Rebooking;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.settlement.Settlement;
import study.air.settlement.SettlementService;
import study.air.ticket.TicketService;

/**
 * 항공권을 판 돈이 언제 매출이 되는지. 어른 한 명의 한 구간에는 운임 말고 공항시설사용료 4,000원, 유류할증료 7,700원, 예매수수료 1,000원이 붙는다.
 * 어느 시험이 끝나도 판 금액은 매출과 공항 몫, 아직 쓰지 않은 쿠폰을 더한 것과 같아야 한다(AirTest).
 */
class RevenueTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired CheckIn checkIn;
    @Autowired Gate gate;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;
    @Autowired SettlementService settlements;
    @Autowired WorkQueue work;
    @Autowired TransactionTemplate tx;

    private LocalDate today;
    private int keys;

    @BeforeEach
    void noon() {
        LocalDateTime now = LocalDateTime.now(clock);
        clock.forward(Duration.between(now, now.toLocalDate().plusDays(1).atTime(12, 0)));
        today = LocalDate.now(clock);
    }

    @Test
    void 판_돈은_맡아_두었다가_손님을_태운_날에_구간마다_매출로_넘긴다() {
        long go = flight("ZX101", tomorrow(9), "M", 50);
        long back = flight("ZX102", "CJU", "GMP", tomorrow(9).plusDays(3), "M", 50);
        Pnr trip = pay(List.of(seg(go, "M"), seg(back, "M")), adult(), child(), infant(1));
        assertThat(trip.total()).isEqualTo(2 * (74_700 + 57_200));
        assertThat(settlements.of(today).held()).isEqualTo(new Settlement.Held(0, List.of(), 263_800));

        fly(go, trip, 1, 2);
        Settlement day = closeAfter(today.plusDays(1));

        assertThat(day.closedAt()).isNotNull();
        assertThat(day.held()).isEqualTo(new Settlement.Held(263_800, List.of(new Settlement.Earned("FLOWN", 3, 125_900, 6_000)), 131_900));
        assertThat(settlements.of(today).closedAt()).as("앞날도 차례로 닫는다").isNotNull();
        assertThat(count("day_closing")).isEqualTo(2);
    }

    @Test
    void 타지_않은_손님의_돈은_돌려주지_않아도_되는_만큼만_매출로_넘긴다() {
        Pnr sale = pay(List.of(seg(flight("ZX101", tomorrow(9), "K", 9), "K")), adult());
        Pnr saver = pay(List.of(seg(flight("ZX103", tomorrow(10), "M", 9), "M")), adult());
        Pnr flexible = pay(List.of(seg(flight("ZX105", tomorrow(11), "Y", 9), "Y")), adult());
        long late = flight("ZX107", tomorrow(12), "K", 9);
        Pnr delayed = pay(List.of(seg(late, "K")), adult());
        disruptions.delay(late, 90, Reason.MAINTENANCE);
        rebooking.run();   // 한 시간 넘게 늦어지면 특가도 모두 돌려받을 수 있다

        Settlement day = closeAfter(today.plusDays(1));

        // 특가와 할인은 운임과 예매수수료만 넘기고, 돌려줘야 할 세금 11,700원씩은 남긴다.
        assertThat(day.held().earned()).containsExactly(new Settlement.Earned("NO_SHOW", 2, 20_900 + 63_000, 0));
        assertThat(day.held().after()).isEqualTo(11_700 + 11_700 + 101_700 + 32_600);
        assertThat(day.differences()).isEmpty();

        assertThat(refund(sale)).isEqualTo(11_700);
        assertThat(refund(flexible)).isEqualTo(85_700);
        assertThat(refund(delayed)).isEqualTo(32_600);
        Settlement next = closeAfter(today.plusDays(2));
        assertThat(next.held().earned()).as("환불은 세 건이지만 남은 돈은 일반 운임에서 뗀 수수료와 예매수수료뿐이다").containsExactly(new Settlement.Earned("KEPT", 3, 16_000, 0));
        assertThat(next.held().after()).as("할인 손님이 아직 찾아가지 않은 세금").isEqualTo(11_700);
        assertThat(refund(saver)).isEqualTo(11_700);
    }

    @Test
    void 환불_수수료는_환불한_날에_변경_수수료는_바꾼_편이_떠난_날에_넘긴다() {
        Pnr refunded = pay(List.of(seg(flight("ZX101", tomorrow(9).plusDays(3), "M", 9), "M")), adult());
        Pnr changed = pay(List.of(seg(flight("ZX103", tomorrow(10).plusDays(3), "M", 9), "M")), adult());
        long to = flight("ZX105", tomorrow(11), "M", 9);
        assertThat(refund(refunded)).isEqualTo(58_700);
        Pnr reissued = tickets.reissue(changed.locator(), "HONG", 1, new SeatClass(to, "M"), 10_000, card());

        assertThat(settlements.of(today).held()).as("닫기 전에는 넘기지 않는다").isEqualTo(new Settlement.Held(0, List.of(), 100_700));
        assertThat(closeAfter(today).held()).isEqualTo(new Settlement.Held(0, List.of(new Settlement.Earned("KEPT", 1, 16_000, 0)), 84_700));
        fly(to, reissued, 1);
        assertThat(closeAfter(today.plusDays(1)).held()).isEqualTo(new Settlement.Held(84_700, List.of(new Settlement.Earned("FLOWN", 1, 80_700, 4_000)), 0));
    }

    @Test
    void 결항으로_옮긴_손님은_옮긴_편이_떠난_날에_처음_산_값으로_넘기고_뜨지_않은_편에서는_넘기지_않는다() {
        long lost = flight("ZX101", tomorrow(9), "M", 9);
        long other = flight("ZX103", tomorrow(15), "Y", 1);
        Pnr moved = pay(List.of(seg(lost, "M")), adult());
        Pnr left = pay(List.of(seg(lost, "M")), adult());
        disruptions.cancel(lost, Reason.WEATHER);
        rebooking.run();
        fly(other, moved, 1);

        Settlement day = closeAfter(today.plusDays(1));
        assertThat(day.held().earned()).containsExactly(new Settlement.Earned("FLOWN", 1, 70_700, 4_000));
        assertThat(day.held().after()).as("옮길 자리가 없어 아직 고르지 않은 손님").isEqualTo(left.total());
    }

    @Test
    void 결항을_알린_손님을_옮기기_전에_날이_바뀌어도_뜨지_않은_편의_돈은_넘기지_않는다() {
        long lost = flight("ZX101", tomorrow(9), "K", 9);
        Pnr stuck = pay(List.of(seg(lost, "K")), adult());
        disruptions.cancel(lost, Reason.WEATHER);

        assertThat(closeAfter(today.plusDays(1)).held()).isEqualTo(new Settlement.Held(32_600, List.of(), 32_600));
        rebooking.run();
        assertThat(refund(stuck)).as("특가도 모두 돌려준다").isEqualTo(32_600);
    }

    @Test
    void 자정을_넘겨_떠난_편은_떠난_날에_넘기고_탑승을_마무리하지_못한_날은_닫지_않는다() {
        long night = flight("ZX109", today.atTime(23, 30), "M", 9);
        long evening = flight("ZX107", today.atTime(20, 0), "M", 9);
        Pnr one = pay(List.of(seg(night, "M")), adult());
        Pnr two = pay(List.of(seg(evening, "M")), adult());
        disruptions.delay(night, 50, Reason.CONNECTION);
        board(night, one, 1);
        board(evening, two, 1);

        clock.forward(Duration.ofHours(15));
        assertThat(settlements.close(today).closedAt()).as("누가 탔는지 아직 모른다").isNull();
        gate.closeDeparted();
        assertThat(settlements.close(today)).satisfies(day -> {
            assertThat(day.closedAt()).isNotNull();
            assertThat(day.held()).isEqualTo(new Settlement.Held(0, List.of(new Settlement.Earned("FLOWN", 1, 70_700, 4_000)), 74_700));
        });
        assertThat(closeAfter(today.plusDays(1)).held().earned()).containsExactly(new Settlement.Earned("FLOWN", 1, 70_700, 4_000));
        assertCode("DAY_NOT_OVER", () -> settlements.closeUntil(LocalDate.now(clock)));
    }

    @Test
    void 맞지_않는_날부터는_열어_두고_풀리면_차례로_닫는다() {
        long flight = flight("ZX101", tomorrow(9).plusDays(9), "M", 9);
        Pnr lost = pay(List.of(seg(flight, "M")), adult());
        jdbc.update("UPDATE pg_transaction SET order_no = -order_no");
        clock.forward(Duration.ofDays(1));
        pay(List.of(seg(flight, "M")), adult());

        assertThat(closeAfter(today.plusDays(1))).satisfies(day -> {
            assertThat(day.differences()).isEmpty();
            assertThat(day.closedAt()).as("전날이 열려 있다").isNull();
            assertThat(day.openFrom()).isEqualTo(today);
            assertThat(day.held().after()).as("닫지 않았어도 센다").isEqualTo(2 * 74_700);
        });
        assertThat(work.open()).hasSize(2).allSatisfy(w -> assertThat(w.note()).startsWith(today + " 정산"));
        assertThat(count("day_closing")).isZero();

        jdbc.update("UPDATE pg_transaction SET order_no = -order_no WHERE order_no < 0");
        assertThat(settlements.closeUntil(today.plusDays(1)).closedAt()).isNotNull();
        assertThat(jdbc.queryForList("SELECT held FROM day_closing ORDER BY business_date", Long.class)).containsExactly(74_700L, 149_400L);
        assertThat(work.open()).as("닫으면 그날 올려 둔 일도 함께 끝난다").isEmpty();
        assertThat(lost.total()).isEqualTo(74_700);
    }

    @Test
    void 판_값과_넘긴_값이_다르면_찾아내어_닫지_않고_고친_다음에는_다시_세어_닫는다() {
        long flight = flight("ZX101", tomorrow(9), "M", 9);
        Pnr flown = pay(List.of(seg(flight, "M")), adult());
        jdbc.update("UPDATE stored_fare_item SET amount = amount + 500 WHERE code = 'YQ'");
        fly(flight, flown, 1);

        assertThat(closeAfter(today.plusDays(1))).satisfies(day -> {
            assertThat(day.closedAt()).isNull();
            assertThat(day.differences()).extracting(Settlement.Difference::reason, Settlement.Difference::locator, Settlement.Difference::ours, Settlement.Difference::company)
                    .containsExactly(tuple(Settlement.Reason.UNUSED, flown.locator(), -500L, 0L));
        });
        assertThat(work.open()).singleElement().satisfies(w -> assertThat(w.note()).isEqualTo("%s 정산: 맡아 둔 돈이 남은 항공권과 다름, 예약 %s, -500원과 0원", today.plusDays(1), flown.locator()));

        jdbc.update("UPDATE stored_fare_item SET amount = amount - 500 WHERE code = 'YQ'");
        assertThat(settlements.closeUntil(today.plusDays(1))).satisfies(day -> {
            assertThat(day.closedAt()).isNotNull();
            assertThat(day.held().earned()).containsExactly(new Settlement.Earned("FLOWN", 1, 70_700, 4_000));
        });

        Pnr refunded = pay(List.of(seg(flight("ZX103", tomorrow(9).plusDays(3), "M", 9), "M")), adult());
        assertThat(refund(refunded)).isEqualTo(58_700);
        jdbc.update("UPDATE stored_fare_item SET amount = amount / 10 WHERE stored_fare_id = (SELECT MAX(id) FROM stored_fare)");
        assertThat(closeAfter(LocalDate.now(clock)).differences()).as("산 값보다 많이 돌려준 것으로 보이면 환불한 날에 찾아낸다")
                .extracting(Settlement.Difference::reason, Settlement.Difference::locator, Settlement.Difference::ours, Settlement.Difference::company)
                .containsExactly(tuple(Settlement.Reason.UNUSED, refunded.locator(), 16_000L, 0L));
        jdbc.update("UPDATE stored_fare_item SET amount = amount * 10 WHERE stored_fare_id = (SELECT MAX(id) FROM stored_fare)");
        jdbc.update("UPDATE coupon SET status = 'VOID' WHERE status = 'RFND'");
        assertThat(settlements.closeUntil(LocalDate.now(clock).minusDays(1)).differences()).as("환불한 구간을 찾지 못해도 오류로 멈추지 않고 알린다")
                .extracting(Settlement.Difference::reason, Settlement.Difference::locator, Settlement.Difference::ours, Settlement.Difference::company)
                .containsExactly(tuple(Settlement.Reason.UNUSED, refunded.locator(), 16_000L, 0L));
        jdbc.update("UPDATE coupon SET status = 'RFND' WHERE status = 'VOID'");
        assertThat(settlements.closeUntil(LocalDate.now(clock).minusDays(1)).held().earned()).containsExactly(new Settlement.Earned("KEPT", 1, 16_000, 0));
    }

    @Test
    void 판_날에_태운_예약의_판매_기록이_틀리면_맡아_둔_돈까지_따로_알리지_않는다() {
        long evening = flight("ZX107", today.atTime(20, 0), "M", 9);
        board(evening, pay(List.of(seg(evening, "M")), adult()), 1);
        jdbc.update("UPDATE sales_entry SET amount = amount + 700");
        assertThat(closeAfter(today).differences()).extracting(Settlement.Difference::reason).containsExactly(Settlement.Reason.SALES);
        jdbc.update("UPDATE sales_entry SET amount = amount - 700");
    }

    @Test
    void 하루가_끝나기_전에는_떠난_편도_떠나지_않은_편도_그대로_맡아_둔다() {
        long morning = flight("ZX101", tomorrow(9), "M", 9);
        Pnr flown = pay(List.of(seg(morning, "M")), adult());
        pay(List.of(seg(flight("ZX109", tomorrow(20), "M", 9), "M")), adult());
        fly(morning, flown, 1);

        settlements.closeUntil(today);
        assertThat(settlements.close(today.plusDays(1))).satisfies(day -> {
            assertThat(day.closedAt()).isNull();
            assertThat(day.held()).isEqualTo(new Settlement.Held(149_400, List.of(), 149_400));
        });
    }

    @Test
    void 가는_편을_놓친_손님이_오는_편을_바꾸어도_가는_편의_돈을_다시_세지_않는다() {
        long go = flight("ZX101", tomorrow(9), "M", 9);
        long back = flight("ZX102", "CJU", "GMP", tomorrow(9).plusDays(3), "M", 9);
        long later = flight("ZX104", "CJU", "GMP", tomorrow(15).plusDays(3), "M", 9);
        Pnr trip = pay(List.of(seg(go, "M"), seg(back, "M")), adult());
        assertThat(closeAfter(today.plusDays(1)).held().earned()).containsExactly(new Settlement.Earned("NO_SHOW", 1, 63_000, 0));

        tickets.reissue(trip.locator(), "HONG", 2, new SeatClass(later, "M"), 10_000, card());   // 가는 편의 쿠폰도 새 번호를 받는다
        clock.forward(Duration.between(LocalDateTime.now(clock), tomorrow(13).plusDays(3)));
        checkIn.checkIn(trip.locator(), "HONG", 2, List.of(new CheckIn.Wish(1, null)), false);
        checkIn.passes(trip.locator(), "HONG", 2).forEach(p -> gate.board(later, p.code()));

        Settlement day = closeAfter(today.plusDays(4));
        assertThat(day.differences()).isEmpty();
        assertThat(day.closedAt()).isNotNull();
        assertThat(day.held().earned()).containsExactly(new Settlement.Earned("FLOWN", 1, 80_700, 4_000));
        assertThat(day.held().after()).as("찾아가지 않은 가는 편의 세금").isEqualTo(11_700);
    }

    @Test
    void 가는_편을_놓친_손님은_오는_편이_결항해도_놓친_편은_산_규정대로_돌려받는다() {
        long go = flight("ZX101", tomorrow(9), "M", 9);
        long back = flight("ZX102", "CJU", "GMP", tomorrow(9).plusDays(3), "M", 9);
        Pnr trip = pay(List.of(seg(go, "M"), seg(back, "M")), adult());
        closeAfter(today.plusDays(1));

        disruptions.cancel(back, Reason.WEATHER);
        rebooking.run();

        long refunded = refund(trip);
        Settlement day = closeAfter(today.plusDays(2));
        assertThat(day.differences()).as("이미 매출로 넘긴 돈까지 돌려주면 여기서 드러난다").isEmpty();
        assertThat(day.held().after()).isZero();
        assertThat(refunded).as("놓친 편의 세금과, 결항한 편의 값 모두").isEqualTo(11_700 + 74_700);
    }

    @Test
    void 태운_날보다_나중에_환불한_예약이_있어도_밀린_날을_차례로_닫는다() {
        long go = flight("ZX101", tomorrow(9), "M", 9);
        long back = flight("ZX102", "CJU", "GMP", tomorrow(9).plusDays(4), "M", 9);
        Pnr trip = pay(List.of(seg(go, "M"), seg(back, "M")), adult());
        fly(go, trip, 1);
        clock.forward(Duration.ofDays(1));
        assertThat(refund(trip)).as("오는 편만").isEqualTo(58_700);

        Settlement last = closeAfter(today.plusDays(2));
        assertThat(last.closedAt()).isNotNull();
        assertThat(last.held()).isEqualTo(new Settlement.Held(74_700, List.of(new Settlement.Earned("KEPT", 1, 16_000, 0)), 0));
        assertThat(work.open()).isEmpty();
    }

    @Test
    void 서버_네_대가_함께_닫아도_한_번만_닫고_쿠폰은_한_번만_매출이_된다() throws Exception {
        long flight = flight("ZX101", today.atTime(20, 0), "M", 50);
        List<Pnr> guests = IntStream.range(0, 20).mapToObj(i -> pay(List.of(seg(flight, "M")), adult())).toList();
        guests.forEach(g -> board(flight, g, 1));
        clock.forward(Duration.ofHours(15));

        assertThat(together(4, no -> settlements.closeUntil(today))).containsOnly("OK");

        assertThat(count("day_closing")).isEqualTo(1);
        assertThat(settlements.of(today).held()).isEqualTo(new Settlement.Held(0, List.of(new Settlement.Earned("FLOWN", 20, 20 * 70_700, 20 * 4_000)), 0));
        assertThat(work.open()).isEmpty();
    }

    @Test
    void 하루를_닫는_동안에도_환불할_수_있고_남은_돈은_한_번만_넘어간다() throws Exception {
        Pnr guest = pay(List.of(seg(flight("ZX101", tomorrow(9), "M", 9), "M")), adult());
        clock.forward(Duration.ofDays(3));
        settlements.closeUntil(today);

        try (var other = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(s -> {
                settlements.close(today.plusDays(1));   // 넘겼지만 아직 커밋하지 않았다
                assertThat(other.submit(() -> refund(guest))).succeedsWithin(5, TimeUnit.SECONDS).isEqualTo(11_700L);
            });
        }
        assertThat(settlements.of(today.plusDays(1)).held().earned()).containsExactly(new Settlement.Earned("NO_SHOW", 1, 63_000, 0));
        assertThat(closeAfter(today.plusDays(3)).held()).isEqualTo(new Settlement.Held(11_700, List.of(new Settlement.Earned("KEPT", 1, 0, 0)), 0));
    }

    @Test
    void 자정_직후에는_아직_닫지_않는다() {
        pay(List.of(seg(flight("ZX101", tomorrow(9), "M", 9), "M")), adult());
        clock.forward(Duration.ofHours(12).plusMinutes(9));
        assertCode("DAY_NOT_OVER", () -> settlements.closeUntil(today));
        clock.forward(Duration.ofMinutes(1));
        assertThat(settlements.closeUntil(today).closedAt()).isNotNull();
    }

    private LocalDateTime tomorrow(int hour) {
        return today.plusDays(1).atTime(hour, 0);
    }

    private Pnr pay(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        Pnr held = pnrs.book(request(segments, passengers));
        return tickets.pay(held.locator(), "HONG", held.total(), card());
    }

    private TicketService.Card card() {
        return new TicketService.Card("test-0001", "key-revenue-" + ++keys);
    }

    private long refund(Pnr pnr) {
        long quoted = tickets.refundQuote(pnr.locator(), "HONG").total();
        tickets.refund(pnr.locator(), "HONG", quoted);
        return quoted;
    }

    /** 이 편에 수속하고 탄다. */
    private void board(long flight, Pnr pnr, Integer... passengers) {
        checkIn.checkIn(pnr.locator(), "HONG", 1, Arrays.stream(passengers).map(no -> new CheckIn.Wish(no, null)).toList(), false);
        checkIn.passes(pnr.locator(), "HONG", 1).forEach(p -> gate.board(flight, p.code()));
    }

    /** 수속이 열릴 때까지 기다렸다가 타고, 비행기가 떠난다. */
    private void fly(long flight, Pnr pnr, Integer... passengers) {
        LocalDateTime leaves = jdbc.queryForObject("SELECT departure_at FROM flight WHERE id = ?", LocalDateTime.class, flight);
        clock.forward(Duration.between(LocalDateTime.now(clock), leaves.minusHours(2)));
        board(flight, pnr, passengers);
        clock.forward(Duration.ofHours(2).plusMinutes(1));
        gate.closeDeparted();
    }

    /** 이날이 지난 새벽에 닫는다. */
    private Settlement closeAfter(LocalDate date) {
        LocalDateTime night = date.plusDays(1).atTime(2, 10);
        if (LocalDateTime.now(clock).isBefore(night)) {
            clock.forward(Duration.between(LocalDateTime.now(clock), night));
        }
        return settlements.closeUntil(date);
    }
}
