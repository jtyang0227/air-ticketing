package study.air.sale;

import java.time.LocalDateTime;
import java.util.List;

/** 특가 화면에 보여 줄 내용. */
public record SaleBoard(Sale sale, List<Item> items) {
    /** amount는 어른 운임이고, total은 거기에 세금과 수수료를 더한 값이다. 손님에게는 총액으로 알린다. */
    public record Item(long flightId, String flightNo, String origin, String destination,
                       LocalDateTime departureAt, LocalDateTime arrivalAt, String bookingClass, int available, long amount, long total) {
    }

    public boolean soldOut() {
        return items.stream().allMatch(i -> i.available() == 0);
    }
}
