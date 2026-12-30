package study.air.ticket;

import java.util.List;

import study.air.fare.FareItem;
import study.air.fare.Fares;

/**
 * 한 구간을 바꿀 때 더 내는 돈. charge가 0보다 작으면 그만큼 돌려받는다. changeFee는 charge에 들어 있다.
 * seatRefund는 옛 편에 미리 산 자리의 값이다. 새 편에는 그 자리가 없으므로 돌려주고, charge에서 이미 뺐다.
 * waived면 결항이나 지연 때문에 자리 값 말고는 돈을 움직이지 않고 바꾼다.
 */
public record ReissueQuote(long charge, long changeFee, long seatRefund, long newTotal, boolean waived, List<FareItem> items) {
    static ReissueQuote of(Fares.Stored before, int segmentNo, List<FareItem> items, long changeFee, boolean waived) {
        long total = FareItem.total(items);
        return new ReissueQuote(total - before.total(), changeFee, before.total() - FareItem.total(before.movedFrom(segmentNo)), total, waived, items);
    }

    static ReissueQuote free(Fares.Stored before, int segmentNo) {
        return of(before, segmentNo, before.movedFrom(segmentNo), 0, true);
    }
}
