package study.air.flight;

import java.time.LocalDateTime;

public record Flight(long id, String flightNo, String origin, String destination,
                     LocalDateTime departureAt, LocalDateTime arrivalAt) {
}
