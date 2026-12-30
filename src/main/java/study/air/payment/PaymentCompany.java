package study.air.payment;

import java.util.Optional;

import study.air.common.Outside;

/**
 * 바깥에 있는 결제 회사. 주문번호 하나에 거래가 하나뿐이어서, 같은 주문번호로 다시 부르면 처음 거래를 그대로 돌려준다.
 * 오래 걸리거나 답이 없을 수 있으므로 DB 트랜잭션을 열어 둔 채로 부르지 않는다.
 */
@Outside(value = "결제 회사", answers = PaymentCompany.Declined.class)
public interface PaymentCompany {
    /** 카드 번호는 우리 서버에 오지 않는다. 결제창이 준 표(cardToken)만 넘기고, 거래 번호를 받는다. */
    String approve(long orderNo, long amount, String cardToken) throws Declined, NoAnswer;

    /** 승인한 거래의 전부나 일부를 되돌린다. */
    String cancel(long orderNo, String approvedNo, long amount) throws NoAnswer;

    /** 주문번호로 찾은 거래 번호. 기록이 없으면 비어 있다. */
    Optional<String> find(long orderNo) throws NoAnswer;

    class Declined extends Exception {
        public Declined(String reason) {
            super(reason);
        }
    }

    /** 답을 받지 못했다. 거래가 됐는지 안 됐는지 알 수 없다. */
    class NoAnswer extends Exception {
        public NoAnswer(String message) {
            super(message);
        }
    }
}
