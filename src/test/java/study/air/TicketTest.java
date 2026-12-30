package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import study.air.common.WorkQueue;
import study.air.flight.SeatClass;
import study.air.payment.Payment;
import study.air.payment.PaymentCompany;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.Pnr.Status;
import study.air.pnr.PnrService;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.RefundQuote;
import study.air.ticket.ReissueQuote;
import study.air.ticket.TicketMapper;
import study.air.ticket.TicketService;

/** 결제, 발권, 무효, 환불, 재발행. 돈과 좌석이 맞는지는 AirTest가 시험마다 끝에 확인한다. */
class TicketTest extends AirTest {
    private static final String GOOD = "test-0001";
    private static final String DECLINED = "test-0002";
    private static final String ANSWER_LOST = "test-0003";
    private static final String NO_ANSWER = "test-0004";

    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired PaymentRecovery recovery;
    @Autowired WorkQueue work;
    @MockitoSpyBean TicketMapper ticketMapper;
    @MockitoSpyBean PaymentCompany company;

    // ---------- 발권 ----------

    @Test
    void 결제하면_유아까지_승객마다_한_장_구간마다_쿠폰_한_장이_나온다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 9);
        long back = flight("ZX102", day.plusDays(2).atTime(9, 0), "M", 9);
        Pnr held = pnrs.book(request(List.of(seg(go, "Y"), seg(back, "M")), adult(), child(), infant(1)));

        // 어른 89,000+62,000, 어린이 75%(66,700+46,500), 구간마다 세금과 수수료 어른 12,700, 어린이 10,700, 유아 0
        assertThat(held.total()).isEqualTo(151_000 + 113_200 + 2 * 12_700 + 2 * 10_700);

        Pnr paid = pay(held, GOOD, "key-00000001");

        assertThat(paid.status()).isEqualTo(Status.TICKETED);
        assertThat(paid.tickets()).hasSize(3).allSatisfy(t -> {
            assertThat(t.ticketNo()).matches("000\\d{10}");
            assertThat(t.coupons()).extracting(Pnr.Coupon::flightNo).containsExactly("ZX101", "ZX102");
            assertThat(t.coupons()).extracting(Pnr.Coupon::status).containsOnly("OPEN");
        });
    }

    @Test
    void 결제_버튼을_스무_번_눌러도_돈은_한_번_항공권은_한_벌이다() throws Exception {
        Pnr held = book("Y", 9);

        List<String> outcome = together(20, i -> pay(held, GOOD, "key-00000001"));

        assertThat(outcome).containsOnly("OK");
        assertThat(count("pg_transaction")).isEqualTo(1);
        assertThat(retrieve(held).tickets()).hasSize(1);
    }

    @Test
    void 두_화면에서_따로_결제해도_한쪽만_된다() throws Exception {
        Pnr held = book("Y", 9);

        List<String> outcome = together(10, i -> pay(held, GOOD, "key-0000000" + i));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(1);
        assertThat(outcome).filteredOn(c -> !c.equals("OK")).allMatch(c -> c.equals("PAYMENT_IN_PROGRESS") || c.equals("ALREADY_TICKETED"));
        assertThat(count("pg_transaction")).isEqualTo(1);
    }

    @Test
    void 카드가_거절되면_예약은_그대로이고_다른_카드로_다시_낼_수_있다() {
        Pnr held = book("Y", 9);

        assertCode("PAYMENT_FAILED", () -> pay(held, DECLINED, "key-00000001"));
        assertThat(retrieve(held).status()).isEqualTo(Status.HELD);
        assertCode("PAYMENT_FAILED", () -> pay(held, GOOD, "key-00000001"));   // 같은 키는 처음 결과 그대로
        assertThat(pay(held, GOOD, "key-00000002").status()).isEqualTo(Status.TICKETED);
    }

    @Test
    void 승인했다는_답이_끊기면_결제_회사에_물어_발권을_마친다() {
        Pnr held = book("Y", 9);

        assertThat(pay(held, ANSWER_LOST, "key-00000001").status()).isEqualTo(Status.TICKETING);
        assertCode("PAYMENT_IN_PROGRESS", () -> pay(held, GOOD, "key-00000002"));
        assertCode("PAYMENT_IN_PROGRESS", () -> pnrs.cancel(held.locator(), "HONG"));

        recover();
        recover();

        assertThat(retrieve(held).tickets()).hasSize(1);
        assertThat(count("pg_transaction")).isEqualTo(1);
    }

    @Test
    void 여러_서버가_함께_확인해도_항공권은_한_벌이다() throws Exception {
        Pnr held = book("Y", 9);
        pay(held, ANSWER_LOST, "key-00000001");

        together(8, i -> recover());

        assertThat(retrieve(held).tickets()).hasSize(1);
        assertThat(retrieve(held).status()).isEqualTo(Status.TICKETED);
        assertThat(count("pg_transaction")).isEqualTo(1);
    }

    @Test
    void 승인하지_못한_채_답이_없으면_예약을_결제_전으로_되돌린다() {
        Pnr held = book("Y", 9);

        assertThat(pay(held, NO_ANSWER, "key-00000001").status()).isEqualTo(Status.TICKETING);
        recover();

        assertThat(retrieve(held).status()).isEqualTo(Status.HELD);
        assertThat(count("pg_transaction")).isZero();
        assertThat(pay(held, GOOD, "key-00000002").status()).isEqualTo(Status.TICKETED);
    }

    @Test
    void 돈은_받았는데_항공권을_만들지_못하면_승인을_취소한다() {
        Pnr held = book("Y", 9);
        doThrow(new QueryTimeoutException("저장 실패")).when(ticketMapper).issue(anyLong(), anyLong(), any());

        assertCode("ISSUE_FAILED", () -> pay(held, GOOD, "key-00000001"));

        assertThat(retrieve(held).status()).isEqualTo(Status.HELD);
        assertThat(count("ticket")).isZero();
        assertThat(atCompany()).isZero();
    }

    @Test
    void 화면에서_본_금액과_다르거나_여정이_바뀌었으면_결제하지_않는다() {
        Pnr held = book("Y", 9);
        long other = flight("ZX105", day.atTime(15, 0), "M", 9);

        assertCode("PRICE_CHANGED", () -> tickets.pay(held.locator(), "HONG", held.total() - 1, card(GOOD, "key-00000001")));

        Pnr changed = pnrs.changeSegment(held.locator(), "HONG", 1, new SeatClass(other, "M"));
        assertThat(changed.total()).isEqualTo(62_000 + 12_700);
        assertCode("PRICE_CHANGED", () -> pay(held, GOOD, "key-00000002"));
        assertThat(pay(changed, GOOD, "key-00000003").status()).isEqualTo(Status.TICKETED);
        assertThat(count("pg_transaction")).isEqualTo(1);
    }

    @Test
    void 예약할_때_본_총액과_지금_값이_다르면_예약하지_않는다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 9);
        BookingRequest seen = new BookingRequest(List.of(seg(flight, "Y")), List.of(adult()), "010-0000-0000", 101_700L, false);
        jdbc.update("UPDATE inventory SET amount = 95000");

        assertCode("PRICE_CHANGED", () -> pnrs.book(seen));
        assertThat(available(flight, "Y")).isEqualTo(9);
    }

    @Test
    void 다른_결제에_쓴_키와_발권_시한이_지난_예약은_받지_않는다() {
        Pnr one = book("Y", 9);
        Pnr two = pnrs.book(request(List.of(seg(one.segments().getFirst().flightId(), "Y")), adult()));
        pay(one, GOOD, "key-00000001");

        assertCode("KEY_REUSED", () -> pay(two, GOOD, "key-00000001"));
        clock.forward(Duration.ofHours(25));
        assertCode("TIME_LIMIT_PASSED", () -> pay(two, GOOD, "key-00000002"));
    }

    // ---------- 무효와 환불 ----------

    @Test
    void 발권한_날에는_수수료_없이_무효로_하고_다음_날부터는_환불해야_한다() {
        Pnr one = pay(book("M", 9), GOOD, "key-00000001");
        Pnr two = pay(pnrs.book(request(List.of(seg(one.segments().getFirst().flightId(), "M")), adult())), GOOD, "key-00000002");

        assertCode("TICKETED_PNR", () -> pnrs.cancel(one.locator(), "HONG"));
        Pnr voided = tickets.voidTickets(one.locator(), "HONG");
        tickets.voidTickets(one.locator(), "HONG");

        assertThat(voided.status()).isEqualTo(Status.CANCELLED);
        assertThat(voided.tickets().getFirst().status()).isEqualTo("VOID");
        assertThat(voided.refunded()).isEqualTo(one.total());
        assertThat(atCompany()).isEqualTo(two.total());
        assertThat(available(one.segments().getFirst().flightId(), "M")).isEqualTo(8);
        clock.forward(Duration.ofDays(1));
        assertCode("VOID_DAY", () -> tickets.voidTickets(two.locator(), "HONG"));
    }

    @Test
    void 환불_금액은_운임_이름표와_출발까지_남은_날로_정한다() {
        // 세금 가운데 돌려주는 것은 공항시설사용료 4,000과 유류할증료 7,700, 예매수수료 1,000은 돌려주지 않는다.
        assertRefund("Y", Duration.ZERO, 89_000 + 11_700);
        assertRefund("Y", Duration.ofDays(5), 89_000 - 5_000 + 11_700);
        assertRefund("M", Duration.ZERO, 62_000 - 5_000 + 11_700);
        assertRefund("M", Duration.ofDays(5), 62_000 - 15_000 + 11_700);
        assertRefund("M", Duration.ofDays(11), 11_700);      // 떠난 뒤에는 할인 운임을 돌려주지 않는다
        assertRefund("K", Duration.ZERO, 11_700);
    }

    @Test
    void 환불을_동시에_열_번_눌러도_돈은_한_번만_돌아간다() throws Exception {
        Pnr paid = pay(book("M", 9), GOOD, "key-00000001");
        long refund = tickets.refundQuote(paid.locator(), "HONG").total();

        List<String> outcome = together(10, i -> tickets.refund(paid.locator(), "HONG", refund));

        assertThat(outcome).containsOnly("OK");
        assertThat(atCompany()).isEqualTo(paid.total() - refund);
        assertThat(retrieve(paid).tickets().getFirst().coupons().getFirst().status()).isEqualTo("RFND");
        assertCode("PRICE_CHANGED", () -> {
            Pnr other = pay(book("M", 9, "ZX777"), GOOD, "key-00000002");
            tickets.refund(other.locator(), "HONG", 1);
        });
    }

    @Test
    void 돌려줄_돈이_나가지_않으면_직원에게_알리고_나가면_목록에서_내린다() throws Exception {
        Pnr paid = pay(book("Y", 9, "ZX101"), GOOD, "key-00000001");
        doThrow(new PaymentCompany.NoAnswer("결제 회사가 답하지 않습니다.")).when(company).cancel(anyLong(), any(), anyLong());
        tickets.voidTickets(paid.locator(), "HONG");
        recover();
        recover();
        assertThat(work.open()).extracting(WorkQueue.Item::locator).containsExactly(paid.locator());
        assertThat(atCompany()).isEqualTo(paid.total());

        reset(company);
        recover();
        assertThat(atCompany()).isZero();
        assertThat(work.open()).isEmpty();
    }

    @Test
    void 이미_탄_구간은_환불에서_빼고_탑승_수속을_마쳤으면_멈춘다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 9);
        long back = flight("ZX102", day.plusDays(9).atTime(9, 0), "Y", 9);
        Pnr paid = pay(pnrs.book(request(List.of(seg(go, "Y"), seg(back, "Y")), adult())), GOOD, "key-00000001");

        jdbc.update("UPDATE coupon SET status = 'CKIN' WHERE coupon_no = 1");
        assertCode("COUPON_CHECKED_IN", () -> tickets.refundQuote(paid.locator(), "HONG"));
        jdbc.update("UPDATE coupon SET status = 'FLWN' WHERE coupon_no = 1");
        assertCode("COUPON_USED", () -> tickets.voidTickets(paid.locator(), "HONG"));

        RefundQuote quote = tickets.refundQuote(paid.locator(), "HONG");
        assertThat(quote.lines()).extracting(RefundQuote.Line::segmentNo).containsExactly(2);
        Pnr refunded = tickets.refund(paid.locator(), "HONG", quote.total());
        assertThat(refunded.tickets().getFirst().coupons()).extracting(Pnr.Coupon::status).containsExactly("FLWN", "RFND");
        assertThat(available(back, "Y")).isEqualTo(9);
        assertThat(available(go, "Y")).isEqualTo(8);
    }

    /** 쿠폰의 일곱 상태 가운데 아직 쓰지 않은 것(OPEN)만 셋 다 된다. */
    @Test
    void 쓰지_않은_쿠폰만_무효와_환불과_재발행을_할_수_있다() {
        Pnr paid = pay(book("M", 9), GOOD, "key-00000001");
        SeatClass other = new SeatClass(flight("ZX105", day.plusDays(1).atTime(9, 0), "M", 3), "M");
        List<ThrowingCallable> all = List.of(() -> tickets.voidQuote(paid.locator(), "HONG"), () -> tickets.refundQuote(paid.locator(), "HONG"),
                () -> tickets.reissueQuote(paid.locator(), "HONG", 1, other));

        Map.of("CKIN", "COUPON_CHECKED_IN", "LFTD", "COUPON_CHECKED_IN", "FLWN", "COUPON_USED", "EXCH", "COUPON_USED", "RFND", "COUPON_USED",
                "VOID", "COUPON_USED").forEach((status, code) -> {
            jdbc.update("UPDATE coupon SET status = ?", status);
            all.forEach(one -> assertCode(code, one));
        });
        jdbc.update("UPDATE coupon SET status = 'OPEN'");
        all.forEach(one -> assertThatCode(one).doesNotThrowAnyException());
    }

    // ---------- 재발행 ----------

    @Test
    void 재발행은_차액과_수수료를_받고_옛_번호를_남긴_새_항공권을_만든다() {
        Pnr paid = pay(book("M", 9), GOOD, "key-00000001");
        long from = paid.segments().getFirst().flightId();
        long to = flight("ZX105", day.plusDays(1).atTime(9, 0), "Y", 3);

        ReissueQuote quote = tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(to, "Y"));
        assertThat(quote.charge()).isEqualTo(89_000 - 62_000 + 10_000);
        assertCode("CARD_REQUIRED", () -> tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(to, "Y"), quote.charge(), null));
        Pnr changed = tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(to, "Y"), quote.charge(), card(GOOD, "key-00000002"));

        assertThat(changed.tickets()).extracting(Pnr.Ticket::status).containsExactly("EXCHANGED", "ISSUED");
        assertThat(changed.tickets().getLast().originalNo()).isEqualTo(paid.tickets().getFirst().ticketNo());
        assertThat(changed.tickets().getFirst().coupons().getFirst().status()).isEqualTo("EXCH");
        assertThat(changed.total()).isEqualTo(paid.total() + quote.charge());
        assertThat(available(from, "M")).isEqualTo(9);
        assertThat(available(to, "Y")).isEqualTo(2);
        assertCode("VOID_REISSUED", () -> tickets.voidTickets(paid.locator(), "HONG"));

        // 환불은 나중에 낸 차액부터 거슬러 원래 카드 승인 두 건에 나눠 돌려준다.
        long refund = tickets.refundQuote(paid.locator(), "HONG").total();
        assertThat(refund).isEqualTo(89_000 + 11_700);
        tickets.refund(paid.locator(), "HONG", refund);
        assertThat(jdbc.queryForList("SELECT amount FROM pg_transaction WHERE type = 'CANCEL' ORDER BY amount", Long.class))
                .containsExactly(quote.charge(), refund - quote.charge());
    }

    @Test
    void 재발행_결제가_거절되면_옛_항공권이_그대로_살아_있다() {
        Pnr paid = pay(book("M", 9), GOOD, "key-00000001");
        long to = flight("ZX105", day.plusDays(1).atTime(9, 0), "Y", 3);

        assertCode("PAYMENT_FAILED", () -> tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(to, "Y"), 37_000, card(DECLINED, "key-00000002")));

        assertThat(retrieve(paid)).isEqualTo(paid);
        assertThat(available(to, "Y")).isEqualTo(3);
    }

    @Test
    void 재발행_결제의_답이_끊기면_새_편_좌석을_잡아_둔_채로_확인한다() {
        Pnr paid = pay(book("M", 9), GOOD, "key-00000001");
        long to = flight("ZX105", day.plusDays(1).atTime(9, 0), "Y", 3);

        Pnr waiting = tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(to, "Y"), 37_000, card(ANSWER_LOST, "key-00000002"));
        assertThat(waiting.status()).isEqualTo(Status.TICKETING);
        assertThat(available(to, "Y")).isEqualTo(2);
        booksBalance();
        recover();

        assertThat(retrieve(paid).tickets()).extracting(Pnr.Ticket::status).containsExactly("EXCHANGED", "ISSUED");
    }

    @Test
    void 더_싼_편으로_바꾸면_카드_없이_남는_돈을_돌려주고_특가로는_바꿀_수_없다() {
        Pnr paid = pay(book("Y", 9), GOOD, "key-00000001");
        long to = flight("ZX105", day.plusDays(1).atTime(9, 0), "M", 3);
        flights.addInventory(to, "K", 4, 19_900);

        assertCode("SALE_FARE", () -> tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(to, "K")));
        Pnr changed = tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(to, "M"), -27_000, null);

        assertThat(changed.segments().getFirst().flightNo()).isEqualTo("ZX105");
        assertThat(atCompany()).isEqualTo(paid.total() - 27_000);
        Pnr sale = pay(book("K", 9, "ZX107"), GOOD, "key-00000002");
        assertCode("REISSUE_NOT_ALLOWED", () -> tickets.reissueQuote(sale.locator(), "HONG", 1, new SeatClass(to, "M")));
    }

    @Test
    void 같은_예약을_동시에_서로_다른_편으로_바꾸면_하나만_남는다() throws Exception {
        Pnr paid = pay(book("Y", 9), GOOD, "key-00000001");
        long a = flight("ZX105", day.plusDays(1).atTime(9, 0), "Y", 9);
        long b = flight("ZX107", day.plusDays(2).atTime(9, 0), "Y", 9);

        together(8, i -> tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(i % 2 == 0 ? a : b, "Y"), 0, null));

        assertThat(retrieve(paid).tickets()).filteredOn(t -> t.status().equals("ISSUED")).hasSize(1);
        assertThat(available(a, "Y") + available(b, "Y")).isEqualTo(17);
    }

    @Test
    void 두_편의_손님이_서로_상대_편으로_동시에_바꿔도_멈추지_않는다() throws Exception {
        long a = flight("ZX101", day.atTime(9, 0), "Y", 40);
        long b = flight("ZX105", day.atTime(15, 0), "Y", 40);
        List<Pnr> paid = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            paid.add(pay(pnrs.book(request(List.of(seg(i % 2 == 0 ? a : b, "Y")), adult())), GOOD, "key-000000" + (10 + i)));
        }

        List<String> outcome = together(30, i -> tickets.reissue(paid.get(i).locator(), "HONG", 1, new SeatClass(i % 2 == 0 ? b : a, "Y"), 0, null));

        assertThat(outcome).containsOnly("OK");
        assertThat(available(a, "Y")).isEqualTo(25);
    }

    @Test
    void 확인증의_결제_내역에는_실제로_오간_돈만_나오고_이름이_맞아야_준다() {
        Pnr held = book("Y", 9);
        assertCode("PAYMENT_FAILED", () -> pay(held, DECLINED, "key-00000001"));
        pay(held, GOOD, "key-00000002");
        clock.forward(Duration.ofDays(1));
        long back = held.total() - 1_000;   // 발권 수수료는 돌려주지 않는다
        tickets.refund(held.locator(), "HONG", back);

        assertThat(tickets.payments(held.locator().toLowerCase(), "hong"))
                .extracting(Payment.Line::type, Payment.Line::purpose, Payment.Line::amount, Payment.Line::status, Payment.Line::cardLast4)
                .containsExactly(tuple(Payment.Type.APPROVE, Payment.Purpose.ISSUE, held.total(), Payment.Status.DONE, "0001"),
                        tuple(Payment.Type.CANCEL, Payment.Purpose.REFUND, back, Payment.Status.DONE, "0001"));
        assertCode("PNR_NOT_FOUND", () -> tickets.payments(held.locator(), "KIM"));
        assertCode("PNR_NOT_FOUND", () -> tickets.payments("ZZZZZZ", "HONG"));
    }

    // ---------- 도구 ----------

    private Pnr book(String bookingClass, int seats) {
        return book(bookingClass, seats, "ZX101");
    }

    private Pnr book(String bookingClass, int seats, String no) {
        return pnrs.book(request(List.of(seg(flight(no, day.atTime(9, 0), bookingClass, seats), bookingClass)), adult()));
    }

    private Pnr pay(Pnr pnr, String token, String key) {
        return tickets.pay(pnr.locator(), "HONG", pnr.total(), card(token, key));
    }

    private Pnr retrieve(Pnr pnr) {
        return pnrs.retrieve(pnr.locator(), "HONG");
    }

    private static TicketService.Card card(String token, String key) {
        return new TicketService.Card(token, key);
    }

    private void recover() {
        recovery.finishBefore(LocalDateTime.now(clock).plusSeconds(1));
    }

    private void assertRefund(String bookingClass, Duration later, long expected) {
        Pnr paid = pay(book(bookingClass, 9, "ZX" + (100 + count("flight"))), GOOD, "key-refund-" + count("payment"));
        clock.forward(later);
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).as(bookingClass + " " + later).isEqualTo(expected);
        assertThat(tickets.refund(paid.locator(), "HONG", expected).refunded()).isEqualTo(expected);
        clock.forward(later.negated());
    }

    /** 결제 회사에 남아 있는 돈. */
    private long atCompany() {
        return jdbc.queryForObject("SELECT NVL(SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END), 0) FROM pg_transaction", Long.class);
    }
}
