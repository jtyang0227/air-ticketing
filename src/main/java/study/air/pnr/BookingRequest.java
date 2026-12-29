package study.air.pnr;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import study.air.fare.PassengerType;
import study.air.flight.SeatClass;

/**
 * expectedTotal은 손님이 화면에서 본 총액이다. 적으면 지금 매긴 값과 비교한다.
 * waitlist가 참이면 좌석이 없을 때 거절하는 대신 대기로 받는다.
 */
public record BookingRequest(
        @NotEmpty @Size(max = 4) List<@NotNull @Valid Segment> segments,
        @NotEmpty @Size(max = 18) List<@NotNull @Valid Passenger> passengers,
        @NotNull @Pattern(regexp = "[0-9+\\-]{8,20}") String contactPhone,
        Long expectedTotal,
        Boolean waitlist) {

    public record Segment(@NotNull Long flightId, @NotNull @Pattern(regexp = "[A-Z]") String bookingClass) {
        public SeatClass seat() {
            return new SeatClass(flightId, bookingClass);
        }
    }

    /** 어린이와 유아는 생일을 적는다. associatedAdult는 유아를 안는 어른의 순번(1부터)이고, 유아가 아니면 비운다. */
    public record Passenger(@NotNull PassengerType type,
                            @NotNull @Pattern(regexp = "[A-Za-z]{1,40}") String lastName,
                            @NotNull @Pattern(regexp = "[A-Za-z ]{1,40}") String firstName,
                            LocalDate birthDate,
                            Integer associatedAdult) {
    }

    public boolean waits() {
        return Boolean.TRUE.equals(waitlist);
    }

    List<SeatClass> seats() {
        return segments.stream().map(Segment::seat).toList();
    }

    List<PassengerType> types() {
        return passengers.stream().map(Passenger::type).toList();
    }
}
