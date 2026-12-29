package study.air.ticket;

import java.util.List;

import study.air.fare.FareItem;

/**
 * 한 구간을 바꿀 때 더 내는 돈. charge가 0보다 작으면 그만큼 돌려받는다. changeFee는 charge에 들어 있다.
 * waived면 결항이나 지연 때문에 돈을 움직이지 않고 바꾼다.
 */
public record ReissueQuote(long charge, long changeFee, long newTotal, boolean waived, List<FareItem> items) {
    static ReissueQuote free(long total, List<FareItem> items) {
        return new ReissueQuote(0, 0, total, true, items);
    }

}
