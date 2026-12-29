package study.air.payment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.NewId;

/**
 * 받은 돈을 돌려준다. 항공권을 못 쓰게 만드는 트랜잭션 안에서 돌려줄 돈을 먼저 적고(request),
 * 그 트랜잭션이 끝난 뒤 결제 회사에 보낸다(send). 보내다 실패해도 적어 둔 줄이 남아서 PaymentRecovery가 이어서 보낸다.
 */
@Component
public class Refunds {
    private final PaymentMapper payments;
    private final PaymentCompany company;
    private final Clock clock;

    public Refunds(PaymentMapper payments, PaymentCompany company, Clock clock) {
        this.payments = payments;
        this.company = company;
        this.clock = clock;
    }

    /** 나중에 받은 결제부터 거슬러 올라가며 원래 승인 건에 돌려준다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Payment> request(long pnrId, Payment.Purpose purpose, long amount) {
        List<Payment> cancels = new ArrayList<>();
        long left = amount;
        for (PaymentMapper.Refundable paid : payments.refundable(pnrId)) {
            if (left == 0) {
                break;
            }
            long part = Math.min(left, paid.remaining());
            NewId key = new NewId();
            payments.insertCancel(key, purpose, paid.id(), part, LocalDateTime.now(clock));
            cancels.add(payments.find(key.getId()));
            left -= part;
        }
        if (left > 0) {
            throw new IllegalStateException("받은 돈보다 많이 돌려주려고 했습니다: 예약 " + pnrId + ", 남은 금액 " + left);
        }
        return cancels;
    }

    public void send(Payment cancel) {
        try {
            sendAgain(cancel);
        } catch (PaymentCompany.NoAnswer e) {
            payments.finish(cancel.id(), Payment.Status.UNKNOWN, null, e.getMessage(), LocalDateTime.now(clock));
        }
    }

    /** 같은 주문번호로 여러 번 보내도 결제 회사가 한 번만 돌려준다. */
    public void sendAgain(Payment cancel) throws PaymentCompany.NoAnswer {
        String pgNo = company.cancel(cancel.id(), payments.find(cancel.approveId()).pgNo(), cancel.amount());
        payments.finish(cancel.id(), Payment.Status.DONE, pgNo, null, LocalDateTime.now(clock));
    }
}
