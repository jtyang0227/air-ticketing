package study.air.payment;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.common.NewId;

@Mapper
public interface PaymentMapper {
    /** 돌려줄 수 있는 돈이 남은 승인. */
    record Refundable(long id, long remaining) {
    }

    void insertApprove(@Param("key") NewId key, @Param("pnrId") long pnrId, @Param("purpose") Payment.Purpose purpose, @Param("amount") long amount,
                       @Param("idempotencyKey") String idempotencyKey, @Param("cardLast4") String cardLast4, @Param("now") LocalDateTime now);

    void insertCancel(@Param("key") NewId key, @Param("purpose") Payment.Purpose purpose, @Param("approveId") long approveId,
                      @Param("amount") long amount, @Param("now") LocalDateTime now);

    Payment find(long id);

    Payment findByKey(String idempotencyKey);

    /** 아직 끝나지 않은 결제만 바꾼다. 바뀐 줄이 0이면 다른 곳에서 먼저 끝낸 것이다. */
    int finish(@Param("id") long id, @Param("status") Payment.Status status, @Param("pgNo") String pgNo, @Param("reason") String reason,
               @Param("now") LocalDateTime now);

    boolean undone(long approveId);

    /** 나중에 받은 결제부터. */
    List<Refundable> refundable(long pnrId);

    /** 이 예약으로 오간 돈. 거절된 결제는 돈이 움직이지 않았으므로 뺀다. */
    List<Payment.Line> lines(long pnrId);

    /** 이 시각보다 먼저 시작했는데 아직 결과를 모르는 결제. */
    List<Payment> open(@Param("before") LocalDateTime before);
}
