package study.air.practice;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import study.air.payment.PaymentCompany;

/**
 * 결제 회사 흉내. 실제 돈은 움직이지 않는다. 카드 표의 끝 네 자리로 상황을 고른다.
 * 0002 카드사가 거절, 0003 승인했지만 답이 오다가 끊김, 0004 승인하지 못한 채 답이 없음, 나머지는 승인.
 */
@Component
class PracticePaymentCompany implements PaymentCompany {
    @Mapper
    interface Transactions {
        @Select("SELECT pg_no FROM pg_transaction WHERE order_no = #{orderNo}")
        String find(long orderNo);

        @Insert("""
                INSERT INTO pg_transaction (pg_no, order_no, type, original_pg_no, amount, done_at)
                VALUES (#{pgNo}, #{orderNo}, #{type}, #{original,jdbcType=VARCHAR}, #{amount}, #{now})""")
        void add(@Param("pgNo") String pgNo, @Param("orderNo") long orderNo, @Param("type") String type,
                 @Param("original") String original, @Param("amount") long amount, @Param("now") LocalDateTime now);
    }

    private final Transactions transactions;
    private final Clock clock;
    private final Duration oneWay;

    PracticePaymentCompany(Transactions transactions, Clock clock, @Value("${air.pay.delay:0ms}") Duration delay) {
        this.transactions = transactions;
        this.clock = clock;
        this.oneWay = delay.dividedBy(2);
    }

    @Override
    public String approve(long orderNo, long amount, String cardToken) throws Declined, NoAnswer {
        travel();
        if (cardToken.endsWith("0002")) {
            throw new Declined("카드사가 승인을 거절했습니다.");
        }
        if (cardToken.endsWith("0004")) {
            throw new NoAnswer("결제 회사가 시간 안에 답하지 않았습니다.");
        }
        String no = once(orderNo, "APPROVE", null, amount);
        travel();   // 승인은 됐고 답이 돌아오는 길이다. 이때 우리 서버가 꺼지면 돈만 나간 채로 남는다
        if (cardToken.endsWith("0003")) {
            throw new NoAnswer("결제 회사의 답을 받다가 연결이 끊겼습니다.");
        }
        return no;
    }

    @Override
    public String cancel(long orderNo, String approvedNo, long amount) throws NoAnswer {
        travel();
        String no = once(orderNo, "CANCEL", approvedNo, amount);
        travel();
        return no;
    }

    @Override
    public Optional<String> find(long orderNo) {
        return Optional.ofNullable(transactions.find(orderNo));
    }

    private String once(long orderNo, String type, String original, long amount) {
        String no = "PG" + type.charAt(0) + String.format("%012d", orderNo);
        try {
            transactions.add(no, orderNo, type, original, amount, LocalDateTime.now(clock));
        } catch (DuplicateKeyException e) {
            // 같은 주문번호가 다시 왔다. 처음 거래를 그대로 돌려준다.
        }
        return no;
    }

    private void travel() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("DB 트랜잭션을 열어 둔 채로 결제 회사를 부르면 안 됩니다.");
        }
        try {
            Thread.sleep(oneWay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
