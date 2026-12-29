package study.air.settlement;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 하루 정산. 우리 결제 기록(paid), 결제 회사 기록(company), 항공권 판매 기록(sold)을 나란히 놓는다.
 * 세 금액이 같고 differences가 비어 있어야 하루를 닫을 수 있다.
 */
public record Settlement(LocalDate date, Total paid, Total company, List<Sold> sold, List<Difference> differences) {

    /** 받은 돈과 돌려준 돈. */
    public record Total(int approvals, long approved, int cancels, long cancelled) {
    }

    public record Sold(String kind, int count, long amount) {
    }

    public enum Reason {
        /** 결제 회사에는 있는데 우리는 실패했거나 모르는 거래. 손님 돈이 나갔는데 항공권이 없을 수 있어 가장 급하다. */
        ONLY_COMPANY,
        /** 우리는 끝났다고 적었는데 결제 회사에는 없는 거래. 돈을 못 받았을 수 있다. */
        ONLY_OURS,
        /** 두 기록의 금액이 다름. */
        AMOUNT,
        /** 자정 앞뒤로 나뉘어 적힌 거래. 다음 날 정산에서 맞는다. */
        OTHER_DAY,
        /** 판 금액과 받은 금액이 다른 예약. */
        SALES
    }

    public record Difference(Reason reason, Long orderNo, String locator, long ours, long company, LocalDateTime at) {
    }
}
