package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.boarding.CheckIn;
import study.air.boarding.Gate;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Rebooking;
import study.air.fare.FareItem;
import study.air.flight.SeatClass;
import study.air.notice.Notices;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.Pnr.Status;
import study.air.pnr.PnrService;
import study.air.settlement.Settlement;
import study.air.settlement.SettlementService;
import study.air.ticket.Extras.Wish;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.RefundQuote;
import study.air.ticket.ReissueQuote;
import study.air.ticket.TicketService;

/**
 * 추가 수하물과 사전 좌석. 따로 적지 않은 비행기는 94석이라 16줄이고, 문 가까이는 앞 세 줄, 비상구 옆은 8번 줄이다.
 * 자리 값은 넓은 자리 30,000원, 비상구 옆 10,000원, 문 가까이 7,000원, 나머지 3,000원이다.
 * 산 값이 항공권에 적힌 값과 같고 산 자리에 산 손님만 앉는지는 AirTest가 시험마다 끝에 확인한다.
 */
class ExtrasTest extends AirTest {
    private static final String GOOD = "test-0001";
    private static final String DECLINED = "test-0002";
    private static final String ANSWER_LOST = "test-0003";

    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired CheckIn checkIn;
    @Autowired Gate gate;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;
    @Autowired Notices notices;
    @Autowired PaymentRecovery recovery;
    @Autowired SettlementService settlements;

    private long go;
    private int keys;

    @BeforeEach
    void plane() {
        go = flight("ZX101", day.atTime(9, 0), "Y", 94);
    }

    // ---------- 사기 ----------

    @Test
    void 수하물과_자리를_사면_번호가_나오고_총액에_더해진다() {
        long back = flight("ZX102", "CJU", "GMP", day.plusDays(2).atTime(9, 0), "M", 94);
        Pnr paid = ticketed(List.of(seg(go, "Y"), seg(back, "M")), adult(), child());

        Pnr bought = buy(paid, 16_000 + 7_000 + 3_000, new Wish(1, 1, 10, "2A"), new Wish(2, 2, null, "9C"));

        assertThat(bought.status()).isEqualTo(Status.TICKETED);
        assertThat(bought.total()).isEqualTo(paid.total() + 26_000);
        assertThat(bought.extras()).extracting(Pnr.Extra::passengerNo, Pnr.Extra::segmentNo, Pnr.Extra::kg, Pnr.Extra::seatNo, Pnr.Extra::amount)
                .containsExactly(tuple(1, 1, 10, null, 16_000L), tuple(1, 1, null, "2A", 7_000L), tuple(2, 2, null, "9C", 3_000L));
        assertThat(bought.extras()).extracting(Pnr.Extra::docNo).allMatch(no -> no.matches("000\\d{10}")).doesNotContain(ticketNo(paid));
        assertThat(bought.tickets()).extracting(Pnr.Ticket::ticketNo).containsExactlyElementsOf(paid.tickets().stream().map(Pnr.Ticket::ticketNo).toList());

        Pnr more = buy(bought, 8_000, new Wish(1, 1, 5, null));
        assertThat(lines(more, FareItem.BAG)).as("여러 번 사도 한 줄로 더한다").containsExactly(24_000L);
        assertThat(tickets.payments(paid.locator(), "HONG")).extracting(l -> l.purpose() + " " + l.amount())
                .containsExactly("ISSUE " + paid.total(), "EXTRA 26000", "EXTRA 8000");
    }

    @Test
    void 팔_수_없는_것은_까닭을_알리고_하나라도_안_되면_모두_팔지_않는다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult(), adult(), infant(1));

        assertCode("BAG_KG", () -> buy(paid, 1, new Wish(1, 1, 7, null)));
        assertCode("BAG_KG", () -> buy(paid, 40_000, new Wish(1, 1, 25, null)));
        assertCode("EXTRA_EMPTY", () -> buy(paid, 0, new Wish(1, 1, null, null)));
        assertCode("PASSENGER_TWICE", () -> buy(paid, 16_000, new Wish(1, 1, 5, null), new Wish(1, 1, 5, null)));
        assertCode("PASSENGER_NOT_FOUND", () -> buy(paid, 8_000, new Wish(3, 1, 5, null)));   // 안고 타는 유아
        assertCode("SEGMENT_NOT_FOUND", () -> buy(paid, 8_000, new Wish(1, 2, 5, null)));
        assertCode("NO_SUCH_SEAT", () -> buy(paid, 3_000, new Wish(1, 1, null, "17A")));
        assertCode("SEAT_TAKEN", () -> buy(paid, 6_000, new Wish(1, 1, null, "9A"), new Wish(2, 1, null, "9A")));
        assertCode("PRICE_CHANGED", () -> buy(paid, 7_000, new Wish(1, 1, 5, null)));
        assertThat(count("extra")).isZero();
        assertThat(count("payment")).isEqualTo(1);

        buy(paid, 24_000, new Wish(1, 1, 15, null));
        assertCode("BAG_KG", () -> buy(paid, 16_000, new Wish(1, 1, 10, null)));   // 모두 20kg까지
        buy(paid, 3_000, new Wish(1, 1, null, "9A"));
        assertCode("SEAT_BOUGHT", () -> buy(paid, 3_000, new Wish(1, 1, null, "9B")));

        Pnr held = pnrs.book(request(List.of(seg(go, "Y")), adult()));
        assertCode("NOT_TICKETED", () -> buy(held, 8_000, new Wish(1, 1, 5, null)));
    }

    @Test
    void 비상구_옆은_살_때_나이와_도울_수_있는지를_묻고_수속할_때는_다시_묻지_않는다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult(), child(), infant(1), adult());

        assertCode("EXIT_ROW", () -> buyAtExit(paid, new Wish(1, 1, null, "8A")));   // 유아를 안고 탄다
        assertCode("EXIT_ROW", () -> buyAtExit(paid, new Wish(2, 1, null, "8A")));   // 어린이
        assertCode("EXIT_ROW_CONSENT", () -> buy(paid, 10_000, new Wish(4, 1, null, "8A")));
        buyAtExit(paid, new Wish(4, 1, null, "8A"));

        openCheckIn();
        assertThat(seat(checkIn.checkIn(paid.locator(), "HONG", 1, List.of(new CheckIn.Wish(4, null)), false), 4)).isEqualTo("8A");
    }

    @Test
    void 자리_값은_비행기마다_다른_자리의_종류를_따른다() {
        long wide = flight("ZX105", "GMP", "CJU", day.atTime(8, 0), "738-174", "Y", 9);
        long small = flight("ZX301", "PUS", "CJU", day.atTime(8, 30), "AT7-70", "Y", 9);
        Pnr three = ticketed(List.of(seg(wide, "Y")), adult(), adult(), adult());
        Pnr two = ticketed(List.of(seg(small, "Y")), adult(), adult());

        assertCode("NO_SUCH_SEAT", () -> buy(three, 7_000, new Wish(1, 1, null, "4A")));
        buy(three, 30_000 + 7_000 + 3_000, new Wish(1, 1, null, "1A"), new Wish(2, 1, null, "6A"), new Wish(3, 1, null, "17A"));
        buy(two, 7_000 + 3_000, new Wish(1, 1, null, "17A"), new Wish(2, 1, null, "2A"));   // 작은 비행기는 뒷문으로 탄다

        openCheckIn();
        Pnr seated = checkIn.checkIn(three.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, null)), false);
        assertThat(seat(seated, 1)).as("산 넓은 자리에는 그대로 앉는다").isEqualTo("1A");
    }

    /** 많은 손님이 한 자리에 몰리면 서버 안의 줄이 차례를 세워 주어 겹치는 순간이 드물다. 두 명씩 열두 자리를 다투게 해야 겹친다. */
    @Test
    void 두_손님이_한_자리를_함께_사도_한_명만_사고_돈도_한_명만_낸다() throws Exception {
        List<Pnr> guests = IntStream.range(0, 24).mapToObj(i -> ticketed(List.of(seg(go, "Y")), adult())).toList();
        int before = count("pg_transaction");

        for (int i = 0; i < 12; i++) {
            List<Pnr> two = guests.subList(2 * i, 2 * i + 2);
            String seat = "" + (10 + i / 6) + (char) ('A' + i % 6);
            assertThat(together(2, n -> buy(two.get(n), 3_000, new Wish(1, 1, null, seat)))).containsExactlyInAnyOrder("OK", "SEAT_TAKEN");
        }
        assertThat(count("pg_transaction")).isEqualTo(before + 12);
    }

    @Test
    void 사기_단추를_스무_번_눌러도_한_번만_산다() throws Exception {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());

        List<String> outcome = together(20, i -> buy(paid, GOOD, "key-same-0001", 11_000, false, new Wish(1, 1, 5, "10A")));

        assertThat(outcome).containsOnly("OK");
        assertThat(retrieve(paid).extras()).hasSize(2);
        assertThat(count("pg_transaction")).isEqualTo(2);
        assertCode("KEY_REUSED", () -> buy(paid, GOOD, "key-same-0001", 8_000, false, new Wish(1, 1, 5, null)));
    }

    // ---------- 결제가 되지 않았을 때 ----------

    @Test
    void 카드가_거절되면_항공권은_그대로이고_잡아_둔_자리는_풀린다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        Pnr other = ticketed(List.of(seg(go, "Y")), adult());

        assertCode("PAYMENT_FAILED", () -> buy(paid, DECLINED, "key-declined-1", 3_000, false, new Wish(1, 1, null, "10A")));

        assertThat(retrieve(paid)).satisfies(p -> {
            assertThat(p.status()).isEqualTo(Status.TICKETED);
            assertThat(p.total()).isEqualTo(paid.total());
            assertThat(p.extras()).isEmpty();
        });
        assertThat(buy(other, 3_000, new Wish(1, 1, null, "10A")).extras()).hasSize(1);
    }

    @Test
    void 승인했다는_답이_끊기면_자리를_잡아_둔_채로_확인해_마친다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        Pnr other = ticketed(List.of(seg(go, "Y")), adult());

        Pnr waiting = buy(paid, ANSWER_LOST, "key-lost-0001", 3_000, false, new Wish(1, 1, null, "10A"));

        assertThat(waiting.status()).isEqualTo(Status.TICKETING);
        assertThat(waiting.extras()).as("결과를 알기 전에는 산 것으로 보이지 않는다").isEmpty();
        assertCode("SEAT_TAKEN", () -> buy(other, 3_000, new Wish(1, 1, null, "10A")));
        assertCode("PAYMENT_IN_PROGRESS", () -> tickets.refundQuote(paid.locator(), "HONG"));

        recover();
        recover();
        assertThat(retrieve(paid).status()).isEqualTo(Status.TICKETED);
        assertThat(retrieve(paid).extras()).extracting(Pnr.Extra::seatNo).containsExactly("10A");
        assertThat(retrieve(paid).total()).isEqualTo(paid.total() + 3_000);
    }

    @Test
    void 답을_듣기_전에_비행기가_떠났으면_팔지_않고_돈을_돌려준다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        buy(paid, ANSWER_LOST, "key-lost-0001", 8_000, false, new Wish(1, 1, 5, null));

        clock.forward(Duration.between(LocalDateTime.now(clock), day.atTime(9, 1)));   // 서버가 모두 꺼져 있던 하루
        recover();

        assertThat(retrieve(paid).status()).isEqualTo(Status.TICKETED);
        assertThat(retrieve(paid).extras()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END) FROM pg_transaction", Long.class)).isEqualTo(paid.total());
    }

    // ---------- 돌려주기 ----------

    @Test
    void 하나만_취소하면_그_값만_돌려주고_여러_번_눌러도_한_번만_돌려준다() throws Exception {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        Pnr bought = buy(paid, 11_000, new Wish(1, 1, 5, "10A"));
        String bag = bought.extras().stream().filter(e -> e.kg() != null).findFirst().orElseThrow().docNo();

        assertThat(together(10, i -> tickets.returnExtra(paid.locator(), "HONG", bag))).containsOnly("OK");

        assertThat(retrieve(paid).extras()).extracting(Pnr.Extra::seatNo).containsExactly("10A");
        assertThat(retrieve(paid).total()).isEqualTo(paid.total() + 3_000);
        assertThat(tickets.payments(paid.locator(), "HONG")).extracting(l -> l.type() + " " + l.purpose() + " " + l.amount())
                .containsExactly("APPROVE ISSUE " + paid.total(), "APPROVE EXTRA 11000", "CANCEL EXTRA 8000");
        assertCode("EXTRA_NOT_FOUND", () -> tickets.returnExtra(paid.locator(), "HONG", "0009999999999"));
        assertCode("EXTRA_NOT_FOUND", () -> tickets.returnExtra(ticketed(List.of(seg(go, "Y")), adult()).locator(), "HONG", bag));
    }

    @Test
    void 출발_24시간_전부터는_사지도_취소하지도_못하지만_환불하면_함께_돌려받는다() {
        long sale = flight("ZX105", day.atTime(9, 0), "K", 94);
        Pnr paid = ticketed(List.of(seg(sale, "K")), adult());
        Pnr bought = buy(paid, 19_000, new Wish(1, 1, 10, "10A"));

        openCheckIn();

        assertCode("EXTRA_CLOSED", () -> buy(paid, 8_000, new Wish(1, 1, 5, null)));
        assertCode("EXTRA_CLOSED", () -> tickets.returnExtra(paid.locator(), "HONG", bought.extras().getFirst().docNo()));
        RefundQuote quote = tickets.refundQuote(paid.locator(), "HONG");
        assertThat(quote.lines()).singleElement().satisfies(l -> {
            assertThat(l.fareRefundable()).as("특가 운임은 돌려주지 않는다").isFalse();
            assertThat(l.extra()).isEqualTo(19_000);
            assertThat(l.refund()).isEqualTo(l.tax() + l.extra());
        });
        assertThat(tickets.refund(paid.locator(), "HONG", quote.total()).extras()).isEmpty();
    }

    @Test
    void 산_날에_무효로_하면_부가서비스_값까지_모두_돌려받고_자리도_풀린다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        buy(paid, 11_000, new Wish(1, 1, 5, "10A"));

        assertThat(tickets.voidQuote(paid.locator(), "HONG")).isEqualTo(paid.total() + 11_000);
        assertThat(tickets.voidTickets(paid.locator(), "HONG").refunded()).isEqualTo(paid.total() + 11_000);
        assertThat(buy(ticketed(List.of(seg(go, "Y")), adult()), 3_000, new Wish(1, 1, null, "10A")).extras()).hasSize(1);
    }

    // ---------- 편이 바뀔 때 ----------

    @Test
    void 편을_바꾸면_수하물은_따라가고_자리_값은_돌려준다() {
        long later = flight("ZX109", day.plusDays(1).atTime(9, 0), "Y", 94);
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        buy(paid, 11_000, new Wish(1, 1, 5, "10A"));

        ReissueQuote quote = tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(later, "Y"));
        assertThat(quote.seatRefund()).isEqualTo(3_000);
        assertThat(quote.charge()).as("같은 값의 편으로 바꾸면 수수료에서 자리 값을 뺀 만큼").isEqualTo(quote.changeFee() - 3_000);

        Pnr moved = tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(later, "Y"), quote.charge(), card(GOOD));
        assertThat(moved.extras()).extracting(Pnr.Extra::kg).containsExactly(5);
        assertThat(moved.total()).isEqualTo(quote.newTotal());
        assertThat(lines(moved, FareItem.SEAT)).isEmpty();
        assertThat(buy(moved, 7_000, new Wish(1, 1, null, "1A")).extras()).as("새 편의 자리를 다시 살 수 있다").hasSize(2);
        assertThat(buy(ticketed(List.of(seg(go, "Y")), adult()), 3_000, new Wish(1, 1, null, "10A")).extras()).hasSize(1);
    }

    @Test
    void 결항해서_옮기면_수하물은_따라가고_자리_값은_알리고_돌려준다() {
        long next = flight("ZX105", day.atTime(12, 0), "Y", 94);
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult(), adult());
        buy(paid, 14_000, new Wish(1, 1, 5, "10A"), new Wish(2, 1, null, "10B"));

        disruptions.cancel(go, Reason.WEATHER);
        rebooking.run();

        Pnr moved = retrieve(paid);
        assertThat(moved.segments().getFirst().flightId()).isEqualTo(next);
        assertThat(moved.extras()).extracting(Pnr.Extra::kg).containsExactly(5);
        assertThat(moved.total()).isEqualTo(paid.total() + 8_000);
        notices.run();
        assertThat(jdbc.queryForObject("SELECT body FROM sms_message", String.class)).contains("미리 사신 자리 값 6,000원은 돌려드립니다.");
        assertThat(tickets.refundQuote(paid.locator(), "HONG").total()).as("결항한 손님은 낸 돈을 모두 돌려받는다").isEqualTo(paid.total() + 8_000);

        recover();
        assertThat(jdbc.queryForObject("SELECT SUM(amount) FROM pg_transaction WHERE type = 'CANCEL'", Long.class)).isEqualTo(6_000);
    }

    @Test
    void 옮길_편이_없으면_그대로_두었다가_손님이_바꾸거나_환불할_때_정리한다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult());
        Pnr other = ticketed(List.of(seg(go, "Y")), adult());
        buy(paid, 11_000, new Wish(1, 1, 5, "10A"));
        buy(other, 11_000, new Wish(1, 1, 5, "10B"));

        disruptions.cancel(go, Reason.AIRLINE);
        rebooking.run();

        assertCode("FLIGHT_CANCELLED", () -> buy(paid, 8_000, new Wish(1, 1, 5, null)));
        long nextWeek = flight("ZX101", day.plusDays(6).atTime(9, 0), "Y", 94);
        ReissueQuote quote = tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(nextWeek, "Y"));
        assertThat(quote.waived()).isTrue();
        assertThat(quote.charge()).isEqualTo(-3_000);
        assertThat(tickets.reissue(paid.locator(), "HONG", 1, new SeatClass(nextWeek, "Y"), -3_000, null).extras()).extracting(Pnr.Extra::kg).containsExactly(5);
        assertThat(tickets.refundQuote(other.locator(), "HONG").total()).isEqualTo(other.total() + 11_000);
        clock.forward(Duration.ofDays(10).minusHours(1));   // 뜨지 않는 편의 것은 24시간 안에도 취소할 수 있다
        assertThat(tickets.returnExtra(other.locator(), "HONG", retrieve(other).extras().getFirst().docNo()).extras()).hasSize(1);
    }

    // ---------- 수속과 매출 ----------

    @Test
    void 수속하면_산_자리에_앉고_다른_손님은_그_자리를_고르지_못한다() {
        Pnr paid = ticketed(List.of(seg(go, "Y")), adult(), adult());
        Pnr other = ticketed(List.of(seg(go, "Y")), adult());
        buy(paid, 7_000, new Wish(1, 1, null, "1A"));
        openCheckIn();

        assertThat(checkIn.seats(other.locator(), "HONG", 1).taken()).containsExactly("1A");
        assertCode("SEAT_TAKEN", () -> checkIn.checkIn(other.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, "1A")), false));
        assertThat(seat(checkIn.checkIn(other.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, null)), false), 1)).isEqualTo("1B");
        assertCode("SEAT_BOUGHT", () -> checkIn.checkIn(paid.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, "5A")), false));
        assertCode("SEAT_TAKEN", () -> checkIn.checkIn(paid.locator(), "HONG", 1, List.of(new CheckIn.Wish(2, "1A")), false));   // 일행이라도 산 사람의 자리다

        Pnr seated = checkIn.checkIn(paid.locator(), "HONG", 1, List.of(new CheckIn.Wish(2, null), new CheckIn.Wish(1, null)), false);
        assertThat(seat(seated, 1)).isEqualTo("1A");
        assertThat(seat(seated, 2)).isEqualTo("1C");
        checkIn.undo(paid.locator(), "HONG", 1);
        assertCode("SEAT_TAKEN", () -> checkIn.checkIn(other.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, "1A")), false));   // 수속을 취소해도 산 자리는 남는다
    }

    @Test
    void 부가서비스_값도_비행기가_떠나야_매출이_되고_타지_않은_손님에게는_돌려줄_수_있다() {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime departure = today.plusDays(3).atTime(9, 0);
        long flight = flight("ZX103", departure, "Y", 94);
        long sale = flight("ZX105", departure.plusHours(1), "K", 94);
        Pnr flown = ticketed(List.of(seg(flight, "Y")), adult());
        Pnr missed = ticketed(List.of(seg(sale, "K")), adult());
        buy(flown, 15_000, new Wish(1, 1, 5, "1A"));
        buy(missed, 8_000, new Wish(1, 1, 5, null));

        assertThat(close(today).held().after()).as("판 날에는 모두 맡아 둔 돈").isEqualTo(flown.total() + missed.total() + 23_000);

        clock.forward(Duration.between(LocalDateTime.now(clock), departure.minusHours(2)));
        checkIn.checkIn(flown.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, null)), false);
        checkIn.passes(flown.locator(), "HONG", 1).forEach(p -> gate.board(flight, p.code()));
        Settlement closed = close(departure.toLocalDate());

        assertThat(closed.differences()).isEmpty();
        assertThat(closed.held().earned()).extracting(Settlement.Earned::kind, Settlement.Earned::amount)
                .containsExactly(tuple("FLOWN", flown.total() + 15_000 - 4_000), tuple("NO_SHOW", 19_900L + 1_000));   // 공항시설사용료 4,000원은 공항 몫
        assertThat(tickets.refundQuote(missed.locator(), "HONG").total()).as("타지 않은 특가도 세금과 수하물 값은 돌려받는다").isEqualTo(4_000 + 7_700 + 8_000);
    }

    @Test
    void 가는_편을_타고_나서_오는_편의_것을_사고_오는_편만_환불한다() {
        LocalDate today = LocalDate.now(clock);
        long out = flight("ZX103", today.plusDays(1).atTime(9, 0), "Y", 94);
        long back = flight("ZX102", "CJU", "GMP", today.plusDays(5).atTime(9, 0), "Y", 94);
        Pnr trip = ticketed(List.of(seg(out, "Y"), seg(back, "Y")), adult());
        clock.forward(Duration.between(LocalDateTime.now(clock), today.plusDays(1).atTime(7, 0)));
        checkIn.checkIn(trip.locator(), "HONG", 1, List.of(new CheckIn.Wish(1, null)), false);
        checkIn.passes(trip.locator(), "HONG", 1).forEach(p -> gate.board(out, p.code()));
        close(today.plusDays(1));

        assertCode("EXTRA_CLOSED", () -> buy(trip, 8_000, new Wish(1, 1, 5, null)));
        buy(trip, 8_000, new Wish(1, 2, 5, null));

        RefundQuote quote = tickets.refundQuote(trip.locator(), "HONG");
        assertThat(quote.lines()).singleElement().extracting(RefundQuote.Line::segmentNo, RefundQuote.Line::extra).containsExactly(2, 8_000L);
        tickets.refund(trip.locator(), "HONG", quote.total());
        assertThat(close(LocalDate.now(clock)).differences()).isEmpty();
    }

    // ---------- 도구 ----------

    private Pnr ticketed(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        Pnr held = pnrs.book(request(segments, passengers));
        return tickets.pay(held.locator(), "HONG", held.total(), card(GOOD));
    }

    private Pnr buy(Pnr pnr, long total, Wish... wishes) {
        return buy(pnr, GOOD, card(GOOD).idempotencyKey(), total, false, wishes);
    }

    private Pnr buyAtExit(Pnr pnr, Wish wish) {
        return buy(pnr, GOOD, card(GOOD).idempotencyKey(), 10_000, true, wish);
    }

    private Pnr buy(Pnr pnr, String token, String key, long total, boolean helpsAtExit, Wish... wishes) {
        return tickets.buyExtras(pnr.locator(), "HONG", List.of(wishes), helpsAtExit, total, new TicketService.Card(token, key));
    }

    private synchronized TicketService.Card card(String token) {
        return new TicketService.Card(token, "key-extra-" + ++keys);
    }

    private Pnr retrieve(Pnr pnr) {
        return pnrs.retrieve(pnr.locator(), "HONG");
    }

    private void recover() {
        recovery.finishBefore(LocalDateTime.now(clock).plusSeconds(1));
    }

    /** 이 시험의 편에 탑승 수속이 열린 때로 간다. */
    private void openCheckIn() {
        clock.forward(Duration.between(LocalDateTime.now(clock), day.atTime(9, 0).minusHours(24)));
    }

    /** 이날이 지난 새벽에 닫는다. */
    private Settlement close(LocalDate date) {
        LocalDateTime night = date.plusDays(1).atTime(2, 10);
        if (LocalDateTime.now(clock).isBefore(night)) {
            clock.forward(Duration.between(LocalDateTime.now(clock), night));
        }
        return settlements.closeUntil(date);
    }

    private static List<Long> lines(Pnr pnr, String code) {
        return pnr.fare().stream().filter(i -> i.code().equals(code)).map(FareItem::amount).toList();
    }

    private static String ticketNo(Pnr pnr) {
        return pnr.tickets().getFirst().ticketNo();
    }

    private static String seat(Pnr pnr, int passengerNo) {
        return pnr.tickets().stream().filter(t -> t.passengerNo() == passengerNo && t.status().equals("ISSUED")).findFirst().orElseThrow().coupons().getFirst().seatNo();
    }
}
