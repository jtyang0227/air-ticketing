package study.air.pnr;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record BookingRequest(
        @NotEmpty @Size(max = 4) List<@NotNull @Valid Segment> segments,
        @NotEmpty @Size(max = 18) List<@NotNull @Valid Passenger> passengers,
        @NotNull @Pattern(regexp = "[0-9+\\-]{8,20}") String contactPhone) {

    public record Segment(@NotNull Long flightId, @NotNull @Pattern(regexp = "[A-Z]") String bookingClass) {
    }

    /** associatedAdult는 유아를 안는 어른의 순번(1부터)이고, 유아가 아니면 비운다. */
    public record Passenger(@NotNull PassengerType type,
                            @NotNull @Pattern(regexp = "[A-Za-z]{1,40}") String lastName,
                            @NotNull @Pattern(regexp = "[A-Za-z ]{1,40}") String firstName,
                            Integer associatedAdult) {
    }
}
