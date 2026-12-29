package study.air.flight;

import java.time.LocalDateTime;
import java.util.List;

/** 검색 결과 한 편. bookableSeats는 실제로 더 남아 있어도 9까지만 보여 준다. */
public record Availability(long flightId, String flightNo, String origin, String destination,
                           LocalDateTime departureAt, LocalDateTime arrivalAt, List<ClassSeats> classes) {
    public record ClassSeats(String bookingClass, int bookableSeats) {
    }

    /** DB에서 읽은 한 줄(항공편 × 등급). */
    public record Row(long flightId, String flightNo, String origin, String destination,
                      LocalDateTime departureAt, LocalDateTime arrivalAt, String bookingClass, int available) {
    }
}
