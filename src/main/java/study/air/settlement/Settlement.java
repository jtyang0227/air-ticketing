package study.air.settlement;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 하루 정산. 우리 결제 기록(paid), 결제 회사 기록(company), 항공권 판매 기록(sold)을 나란히 놓고,
 * 판 돈 가운데 얼마가 매출이 됐고 얼마를 아직 맡아 두고 있는지(held)를 함께 본다.
 * 세 금액이 같고 differences가 비어 있어야 하루를 닫을 수 있다. 닫지 않았으면 closedAt이 비어 있다.
 * 하루는 차례로만 닫으므로, 아직 닫지 않은 첫날(openFrom)에 걸린 일이 있으면 그 뒤의 날은 맞아도 열려 있다.
 */
public record Settlement(LocalDate date, Total paid, Total company, List<Sold> sold, Held held, List<Difference> differences, LocalDateTime closedAt,
                         LocalDate openFrom) {

    /** 받은 돈과 돌려준 돈. */
    public record Total(int approvals, long approved, int cancels, long cancelled) {
    }

    public record Sold(String kind, int count, long amount) {
    }

    /** 맡아 둔 돈. 항공권을 판 돈은 손님을 태우거나, 돌려주지 않아도 될 때까지 우리 돈이 아니다. before는 전날까지, after는 이날까지다. */
    public record Held(long before, List<Earned> earned, long after) {
    }

    /** 이날 매출로 넘긴 돈. 하루를 닫을 때 넘기므로 그 전에는 비어 있다. airport는 손님에게 받아 공항에 낼 돈이라 매출에 넣지 않는다. */
    public record Earned(String kind, int count, long amount, long airport) {
    }

    public enum Reason {
        /** 결제 회사에는 있는데 우리는 실패했거나 모르는 거래. 손님 돈이 나갔는데 항공권이 없을 수 있어 가장 급하다. */
        ONLY_COMPANY("결제 회사에만 있음"),
        /** 우리는 끝났다고 적었는데 결제 회사에는 없는 거래. 돈을 못 받았을 수 있다. */
        ONLY_OURS("우리 기록에만 있음"),
        /** 두 기록의 금액이 다름. */
        AMOUNT("금액이 다름"),
        /** 자정 앞뒤로 나뉘어 적힌 거래. 다음 날 정산에서 맞는다. */
        OTHER_DAY("다른 날에 적힘"),
        /** 판 금액과 받은 금액이 다른 예약. */
        SALES("판 금액과 받은 금액이 다름"),
        /** 맡아 둔 돈과 아직 쓰지 않은 항공권의 금액이 다른 예약. 매출을 빠뜨렸거나 잘못 넘겼을 수 있다. */
        UNUSED("맡아 둔 돈이 남은 항공권과 다름");

        /** 직원이 볼 일에 적는 말. */
        final String text;

        Reason(String text) {
            this.text = text;
        }
    }

    /** ours와 company는 견준 두 금액이다. SALES면 판 금액과 받은 금액, UNUSED면 맡아 둔 돈과 아직 쓰지 않은 항공권의 금액이다. */
    public record Difference(Reason reason, Long orderNo, String locator, long ours, long company, LocalDateTime at) {
    }
}
