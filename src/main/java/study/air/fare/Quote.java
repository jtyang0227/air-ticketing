package study.air.fare;

import java.util.List;

/** 매긴 값. ticketingMinutes는 예약한 뒤 결제까지 주는 시간이다. */
public record Quote(long total, List<FareItem> items, int ticketingMinutes) {
}
