package study.air.sale;

import java.time.LocalDateTime;
import java.util.List;

/** 특가 화면에 보여 줄 내용. */
public record SaleBoard(Sale sale, List<Item> items) {
    public record Item(long flightId, String flightNo, String origin, String destination,
                       LocalDateTime departureAt, LocalDateTime arrivalAt, String bookingClass, int available, long amount) {
    }

    public boolean soldOut() {
        return items.stream().allMatch(i -> i.available() == 0);
    }
}
