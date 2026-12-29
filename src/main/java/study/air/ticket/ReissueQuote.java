package study.air.ticket;

import java.util.List;

import study.air.fare.FareItem;

/** 한 구간을 바꿀 때 더 내는 돈. charge가 0보다 작으면 그만큼 돌려받는다. changeFee는 charge에 들어 있다. */
public record ReissueQuote(long charge, long changeFee, long newTotal, List<FareItem> items) {
}
