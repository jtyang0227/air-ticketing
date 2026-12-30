package study.air.payment;

import java.time.LocalDateTime;

/** 돈이 한 번 움직인 기록. 승인도 취소도 고치지 않고 새 줄로 남긴다. id는 결제 회사에 보내는 주문번호다. */
public record Payment(long id, long pnrId, Type type, Purpose purpose, Long approveId, long amount, Status status, String cardLast4,
                      String pgNo, String reason) {
    public enum Type {
        APPROVE, CANCEL
    }

    /** EXTRA는 부가서비스를 사거나 하나만 취소한 것이고, UNDO는 돈은 받았는데 항공권을 만들지 못해 바로 되돌린 것이다. */
    public enum Purpose {
        ISSUE, REISSUE, EXTRA, VOID, REFUND, UNDO
    }

    /** 손님에게 보여 주는 결제 한 줄. doneAt은 결과가 나온 때이고, 아직 모르면 부탁한 때다. */
    public record Line(long orderNo, Type type, Purpose purpose, long amount, Status status, String cardLast4, LocalDateTime doneAt) {
    }

    /** UNKNOWN은 결제 회사의 답을 받지 못해 됐는지 안 됐는지 모르는 상태다. */
    public enum Status {
        REQUESTED, DONE, FAILED, UNKNOWN;

        public boolean open() {
            return this == REQUESTED || this == UNKNOWN;
        }
    }
}
