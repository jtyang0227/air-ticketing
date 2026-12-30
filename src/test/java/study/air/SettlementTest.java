package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.common.WorkQueue;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.settlement.Settlement;
import study.air.settlement.Settlement.Reason;
import study.air.settlement.SettlementService;
import study.air.ticket.PaymentRecovery;
import study.air.ticket.Extras;
import study.air.ticket.TicketService;

/** 우리 장부, 결제 회사 장부, 판매 기록을 일부러 어긋나게 해 놓고 찾아내는지 본다. */
class SettlementTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired PaymentRecovery recovery;
    @Autowired SettlementService settlements;
    @Autowired WorkQueue work;
    private long flight;
    private LocalDate today;

    @BeforeEach
    void noon() {
        // 자정 가까이에 돌려도 하루가 나뉘지 않게 낮 열두 시로 맞춘다.
        LocalDateTime now = LocalDateTime.now(clock);
        clock.forward(Duration.between(now, now.toLocalDate().plusDays(1).atTime(12, 0)));
        today = LocalDate.now(clock);
        flight = flight("ZX101", day.plusDays(5).atTime(9, 0), "M", 50);
    }

    @Test
    void 팔고_무효로_하고_환불한_하루는_세_장부가_모두_맞는다() {
        Pnr kept = pay("test-0001", 1);
        Pnr more = tickets.buyExtras(kept.locator(), "HONG", List.of(new Extras.Wish(1, 1, 5, "9A")), false, 11_000, new TicketService.Card("test-0001", "extra-1"));
        tickets.returnExtra(kept.locator(), "HONG", more.extras().getFirst().docNo());
        tickets.voidTickets(pay("test-0001", 2).locator(), "HONG");
        Pnr refunded = pay("test-0003", 3);
        recover();
        tickets.refund(refunded.locator(), "HONG", tickets.refundQuote(refunded.locator(), "HONG").total());

        Settlement day = settlements.of(today);

        assertThat(day.differences()).isEmpty();
        assertThat(day.paid()).isEqualTo(day.company());
        assertThat(day.paid().approvals()).isEqualTo(4);
        assertThat(day.paid().cancels()).isEqualTo(3);
        assertThat(day.sold().stream().mapToLong(Settlement.Sold::amount).filter(amount -> amount > 0).sum()).isEqualTo(day.paid().approved());
        assertThat(day.sold().stream().mapToLong(Settlement.Sold::amount).filter(amount -> amount < 0).sum()).isEqualTo(-day.paid().cancelled());
        assertThat(settlements.of(today.plusDays(1)).paid().approvals()).isZero();
    }

    @Test
    void 우리가_실패로_닫은_뒤에_승인이_뒤늦게_들어오면_찾아낸다() {
        Pnr late = pay("test-0004", 1);
        recover();
        long order = jdbc.queryForObject("SELECT id FROM payment WHERE status = 'FAILED'", Long.class);
        jdbc.update("INSERT INTO pg_transaction (pg_no, order_no, type, amount, done_at) VALUES ('PGLATE', ?, 'APPROVE', 74700, ?)", order, LocalDateTime.now(clock));
        jdbc.update("INSERT INTO pg_transaction (pg_no, order_no, type, amount, done_at) VALUES ('PGSTRANGE', 999999999, 'APPROVE', 5000, ?)", LocalDateTime.now(clock));

        assertThat(settlements.of(today).differences()).extracting(Settlement.Difference::reason, Settlement.Difference::locator, Settlement.Difference::company)
                .containsExactlyInAnyOrder(tuple(Reason.ONLY_COMPANY, late.locator(), 74_700L),
                        tuple(Reason.ONLY_COMPANY, null, 5_000L));
    }

    @Test
    void 없는_거래와_다른_금액과_자정을_넘긴_거래를_까닭별로_나눈다() {
        Pnr missing = pay("test-0001", 1);
        Pnr amount = pay("test-0001", 2);
        Pnr midnight = pay("test-0001", 3);
        pay("test-0001", 4);
        jdbc.update("DELETE FROM pg_transaction WHERE order_no = ?", order(missing));
        jdbc.update("UPDATE pg_transaction SET amount = amount - 1000 WHERE order_no = ?", order(amount));
        jdbc.update("UPDATE pg_transaction SET done_at = done_at - 1 WHERE order_no = ?", order(midnight));

        assertThat(settlements.of(today).differences()).extracting(Settlement.Difference::locator, Settlement.Difference::reason)
                .containsExactlyInAnyOrder(tuple(missing.locator(), Reason.ONLY_OURS),
                        tuple(amount.locator(), Reason.AMOUNT),
                        tuple(midnight.locator(), Reason.OTHER_DAY));
        assertThat(settlements.of(today.minusDays(1)).differences()).extracting(Settlement.Difference::reason).containsExactly(Reason.OTHER_DAY);

        // 자정을 넘긴 거래는 다음 날 맞으므로 직원에게 보내지 않고, 두 번 닫아도 일이 겹쳐 쌓이지 않는다.
        settlements.close(today);
        settlements.close(today);
        assertThat(work.open()).hasSize(2);
    }

    @Test
    void 돈은_받았는데_판매_기록이_빠진_예약을_찾는다() {
        Pnr sold = pay("test-0001", 1);
        jdbc.update("UPDATE sales_entry SET amount = amount - 700");

        assertThat(settlements.of(today).differences()).extracting(Settlement.Difference::reason, Settlement.Difference::locator)
                .containsExactly(tuple(Reason.SALES, sold.locator()));
        jdbc.update("UPDATE sales_entry SET amount = amount + 700");
        assertThat(settlements.of(today).differences()).isEmpty();

        // 판매 기록이 통째로 없어도 받은 돈 쪽에서 찾아낸다.
        jdbc.update("UPDATE sales_entry SET business_date = business_date - 3, amount = 0");
        assertThat(settlements.of(today).differences()).extracting(Settlement.Difference::reason, Settlement.Difference::locator)
                .containsExactly(tuple(Reason.SALES, sold.locator()));
        jdbc.update("UPDATE sales_entry SET amount = ?", sold.total());
    }

    @Test
    void 두_서버가_같은_시각에_정산해도_직원에게는_한_번만_올리고_처리하면_내려간다() throws Exception {
        for (int no = 1; no <= 3; no++) {
            jdbc.update("DELETE FROM pg_transaction WHERE order_no = ?", order(pay("test-0001", no)));
        }
        assertThat(together(4, no -> settlements.close(today))).containsOnly("OK");
        assertThat(work.open()).hasSize(3);

        work.close(work.open().getFirst().id());
        assertThat(work.open()).hasSize(2);
        settlements.close(today);
        assertThat(work.open()).as("풀지 않고 닫은 일은 그날을 다시 정산하면 또 올라온다").hasSize(3);
    }

    private Pnr pay(String card, int no) {
        Pnr held = pnrs.book(request(List.of(seg(flight, "M")), adult()));
        return tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card(card, "key-settle-" + no));
    }

    private long order(Pnr pnr) {
        return jdbc.queryForObject("SELECT p.id FROM payment p JOIN pnr r ON r.id = p.pnr_id WHERE r.locator = ?", Long.class, pnr.locator());
    }

    private void recover() {
        recovery.finishBefore(LocalDateTime.now(clock).plusSeconds(1));
    }
}
