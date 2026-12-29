package study.air.pnr;

import java.time.LocalDateTime;
import java.util.List;

/** 예약 기록. HELD는 좌석만 잡고 아직 발권하지 않은 상태다. */
public record Pnr(String locator, String status, String contactPhone, String ticketingOption,
                  LocalDateTime ticketingLimit, List<Segment> segments, List<Passenger> passengers) {

    public record Segment(int segmentNo, String flightNo, String origin, String destination,
                          LocalDateTime departureAt, LocalDateTime arrivalAt, String bookingClass, int seats) {
    }

    public record Passenger(int passengerNo, PassengerType type, String lastName, String firstName, Integer associatedAdultNo) {
    }

    /** pnr 테이블 한 줄. */
    public record Row(long id, String locator, String status, String contactPhone, String ticketingOption,
                      LocalDateTime ticketingLimit) {
    }

    /** 좌석을 줄이거나 되돌릴 때 쓰는 단위. */
    public record SeatHold(long flightId, String bookingClass, int seats) {
    }
}
