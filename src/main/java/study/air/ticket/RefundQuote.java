package study.air.ticket;

import java.util.List;

/** 지금 환불하면 돌려받는 돈. */
public record RefundQuote(long total, List<Line> lines) {
    /** 돌려받는 구간이 모두 결항이나 지연을 겪어 수수료를 떼지 않았는지. */
    public boolean waived() {
        return lines.stream().allMatch(Line::waived);
    }

    /** 승객 한 명의 한 구간. 운임을 돌려주지 않는 규정이어도 세금(tax)과 부가서비스 값(extra)은 돌려준다. waived면 결항이나 지연 때문에 낸 돈을 모두 돌려준다. */
    public record Line(int passengerNo, int segmentNo, String fareBasis, boolean fareRefundable, long fare, long fee, long tax, long extra, long refund,
                       boolean waived) {
    }
}
