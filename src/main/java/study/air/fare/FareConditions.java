package study.air.fare;

import java.util.List;

/** 파는 상품마다의 조건과, 운임에 더해 받는 돈. 화면과 AIR 에이전트가 같은 것을 본다. */
public record FareConditions(List<Product> products, List<FareMapper.Surcharge> surcharges) {
    /** childPercent는 어린이가 내는 비율, payWithinMinutes는 예약한 뒤 결제까지 주는 시간, bagKg는 돈을 받지 않고 맡아 주는 짐의 무게다. */
    public record Product(String bookingClass, String name, int childPercent, int payWithinMinutes, int bagKg, List<Line> refund, List<Line> change) {
    }

    /** fee는 승객 한 명의 한 구간마다 받는다. */
    public record Line(String when, boolean allowed, long fee) {
    }
}
