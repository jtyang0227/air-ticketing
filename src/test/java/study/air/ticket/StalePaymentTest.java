package study.air.ticket;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.payment.Payment;
import study.air.payment.PaymentMapper;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

/** 두 서버가 같은 결제를 찾아 놓고, 한 서버가 한참 늦게 처리하는 경우. */
class StalePaymentTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired Checkout checkout;
    @Autowired PaymentMapper payments;

    @Test
    void 이미_실패로_닫은_결제에_늦은_승인이_와도_다른_결제를_기다리는_예약에_발권하지_않는다() throws Exception {
        Pnr held = pnrs.book(request(List.of(seg(flight("ZX101", day.atTime(9, 0), "Y", 9), "Y")), adult()));
        tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("test-0004", "key-00000001"));
        Payment first = payments.findByKey("key-00000001");
        checkout.recover(first);
        tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("test-0004", "key-00000002"));

        jdbc.update("INSERT INTO pg_transaction (pg_no, order_no, type, amount, done_at) VALUES ('PGLATE', ?, 'APPROVE', ?, ?)",
                first.id(), first.amount(), LocalDateTime.now(clock));
        checkout.recover(first);

        assertThat(payments.findByKey("key-00000001").status()).isEqualTo(Payment.Status.FAILED);
        assertThat(count("ticket")).isZero();
        checkout.recover(payments.findByKey("key-00000002"));
        assertThat(pnrs.retrieve(held.locator(), "HONG").status()).isEqualTo(Pnr.Status.HELD);
    }
}
