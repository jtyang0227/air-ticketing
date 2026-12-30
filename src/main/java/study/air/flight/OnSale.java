package study.air.flight;

import java.time.LocalDateTime;

/** 특가에 걸린 좌석을 알려 주는 곳. 그런 좌석은 줄을 서야 살 수 있어서 검색에서 따로 알린다. 답은 sale 패키지가 한다. */
public interface OnSale {
    /** 이 좌석을 파는 특가. 끝나지 않은 특가에 걸려 있지 않으면 null이다. */
    Offer find(long flightId, String bookingClass);

    record Offer(long saleId, LocalDateTime opensAt) {
    }
}
