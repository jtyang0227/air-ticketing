package study.air.ticket;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import study.air.common.WorkQueue;
import study.air.payment.Payment;
import study.air.payment.PaymentCompany;
import study.air.payment.PaymentMapper;

/** 결과를 모르는 채로 30초가 지난 결제를 찾아 끝낸다. 답이 끊겼거나 결제하는 도중에 서버가 꺼졌을 때 남는다. */
@Component
public class PaymentRecovery {
    /** 지금 결제하고 있는 손님을 건드리지 않을 만큼. 결제 회사를 부르는 시간 제한보다 길어야 한다. */
    static final Duration WAIT = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(PaymentRecovery.class);

    private final PaymentMapper payments;
    private final Checkout checkout;
    private final WorkQueue work;
    private final Clock clock;

    PaymentRecovery(PaymentMapper payments, Checkout checkout, WorkQueue work, Clock clock) {
        this.payments = payments;
        this.checkout = checkout;
        this.work = work;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 20_000)
    void run() {
        finishBefore(LocalDateTime.now(clock).minus(WAIT));
    }

    public void finishBefore(LocalDateTime time) {
        for (Payment payment : payments.open(time)) {
            try {
                checkout.recover(payment);
            } catch (PaymentCompany.NoAnswer | RuntimeException e) {
                log.warn("결제 {}을 끝내지 못했습니다. 다음 차례에 다시 합니다.", payment.id(), e);
                work.add(WorkQueue.Kind.PAYMENT, payment.pnrId(), "결제 " + payment.id() + "의 결과를 확인하지 못했습니다.");
            }
        }
    }
}
