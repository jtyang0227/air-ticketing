package study.air.disruption;

import java.time.LocalDateTime;
import java.util.List;

import study.air.staff.Mask;

/** 직원이 보는 하루의 운항. */
public record Operations(List<Row> flights, List<Choosing> choosing) {
    /** seats는 파는 좌석, booked는 지금 잡힌 좌석, checkedIn은 탑승 수속한 손님의 수다. 결항이나 지연이 있으면 remaining은 아직 처리하지 않은 예약, 나머지는 처리한 예약의 수다. */
    public record Row(long flightId, String flightNo, String aircraft, String origin, String destination, LocalDateTime departureAt, int delayMinutes, boolean cancelled,
                      String reason, int seats, int booked, int checkedIn, int remaining, int moved, int choice, int closed, int told) {
    }

    /** 결항한 편에 남아 다른 편이나 환불을 골라야 하는 손님. 연락처는 가려서 준다. */
    public record Choosing(String locator, String flightNo, LocalDateTime departureAt, int seats, String contactPhone) {
        Choosing masked() {
            return new Choosing(locator, flightNo, departureAt, seats, Mask.phone(contactPhone));
        }
    }
}
