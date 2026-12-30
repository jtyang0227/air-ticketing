package study.air.ticket;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.Trouble;
import study.air.payment.Payment;
import study.air.payment.PaymentCompany;
import study.air.payment.PaymentMapper;
import study.air.payment.Refunds;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;

/**
 * 결제 회사에 승인을 묻고, 답에 따라 항공권을 만들거나 예약을 되돌린다.
 * 결제 회사를 부르는 동안에는 DB 트랜잭션을 열어 두지 않는다. 답이 늦어도 다른 손님의 연결을 붙잡지 않기 위해서다.
 */
@Component
class Checkout {
    private static final Logger log = LoggerFactory.getLogger(Checkout.class);

    private final PaymentCompany company;
    private final PaymentMapper payments;
    private final Refunds refunds;
    private final TicketDesk desk;
    private final Extras extras;
    private final PnrMapper pnrs;
    private final TransactionTemplate tx;
    private final Clock clock;

    Checkout(PaymentCompany company, PaymentMapper payments, Refunds refunds, TicketDesk desk, Extras extras, PnrMapper pnrs, TransactionTemplate tx,
             Clock clock) {
        this.company = company;
        this.payments = payments;
        this.refunds = refunds;
        this.desk = desk;
        this.extras = extras;
        this.pnrs = pnrs;
        this.tx = tx;
        this.clock = clock;
    }

    void ask(Payment payment, String cardToken) {
        try {
            approved(payment, company.approve(payment.id(), payment.amount(), cardToken));
        } catch (PaymentCompany.Declined e) {
            refused(payment, e.getMessage());
        } catch (PaymentCompany.NoAnswer e) {
            // 승인됐는지 모르므로 성공도 실패도 아니다. 예약을 그대로 두고 PaymentRecovery가 확인하게 한다.
            payments.finish(payment.id(), Payment.Status.UNKNOWN, null, e.getMessage(), LocalDateTime.now(clock));
        } catch (RuntimeException e) {
            if (!Trouble.passing(e)) {
                throw e;
            }
            // 돈은 받았고 항공권만 아직이다. 손님에게는 답이 오지 않은 결제와 똑같이 "확인하는 중"으로 보인다.
            log.warn("결제 {}의 항공권을 아직 만들지 못했습니다. 30초 뒤부터 이어서 합니다.", payment.id(), e);
        }
    }

    /** 결과를 모르는 채로 남은 결제를 결제 회사에 물어 끝낸다. 여러 서버가 함께 해도 finish가 한 번만 통과시킨다. */
    void recover(Payment payment) throws PaymentCompany.NoAnswer {
        if (payment.type() == Payment.Type.CANCEL) {
            refunds.sendAgain(payment);
            return;
        }
        Optional<String> no = company.find(payment.id());
        if (no.isPresent()) {
            approved(payment, no.get());
        } else {
            refused(payment, "결제되지 않았고 돈도 나가지 않았습니다. 다시 결제해 주세요.");
        }
    }

    private void approved(Payment payment, String pgNo) {
        try {
            tx.executeWithoutResult(s -> {
                Pnr.Row row = pnrs.lock(payment.pnrId());
                LocalDateTime now = LocalDateTime.now(clock);
                if (payments.finish(payment.id(), Payment.Status.DONE, pgNo, null, now) == 0) {
                    return;
                }
                switch (payment.purpose()) {
                    case ISSUE -> desk.issue(row, now);
                    case REISSUE -> desk.finishReissue(row, payment, now);
                    case EXTRA -> extras.issue(row, payment, now);
                    default -> throw new IllegalStateException("승인할 일이 아닙니다: " + payment);
                }
            });
        } catch (RuntimeException e) {
            if (Trouble.passing(e)) {
                throw e;   // 데이터베이스가 잠깐 막힌 것뿐이다. 취소하지 않고 두면 PaymentRecovery가 이어서 발권한다.
            }
            log.error("결제 {}은 승인됐지만 항공권을 만들지 못해 승인을 취소합니다.", payment.id(), e);
            undo(payment, pgNo);
        }
    }

    private void refused(Payment payment, String reason) {
        tx.executeWithoutResult(s -> {
            Pnr.Row row = pnrs.lock(payment.pnrId());
            if (payments.finish(payment.id(), Payment.Status.FAILED, null, reason, LocalDateTime.now(clock)) == 1) {
                backToBefore(row, payment);
            }
        });
    }

    /** 돈만 받고 항공권이 없는 상태로 끝나지 않게 한다. */
    private void undo(Payment payment, String pgNo) {
        List<Payment> cancels = tx.execute(s -> {
            Pnr.Row row = pnrs.lock(payment.pnrId());
            if (payments.finish(payment.id(), Payment.Status.DONE, pgNo, "항공권을 만들지 못함", LocalDateTime.now(clock)) == 0) {
                return List.<Payment>of();
            }
            backToBefore(row, payment);
            return refunds.request(payment.pnrId(), Payment.Purpose.UNDO, payment.amount());
        });
        cancels.forEach(refunds::send);
    }

    private void backToBefore(Pnr.Row row, Payment payment) {
        switch (payment.purpose()) {
            case REISSUE -> desk.abandonReissue(row, payment);
            case EXTRA -> extras.abandon(row, payment);
            default -> pnrs.setStatus(row.id(), Pnr.Status.HELD);
        }
    }
}
