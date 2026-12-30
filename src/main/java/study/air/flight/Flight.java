package study.air.flight;

import java.time.LocalDateTime;

/** departureAt과 arrivalAt은 예정 시각이다. 지연은 여기에 덮어쓰지 않고 delayMinutes에 따로 적는다. cabin은 이 편을 띄우는 비행기의 좌석 배치다. */
public record Flight(long id, String flightNo, String origin, String destination,
                     LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, boolean cancelled, String cabin) {
    /** 지연까지 셈한 출발 시각. */
    public LocalDateTime leavesAt() {
        return departureAt.plusMinutes(delayMinutes);
    }

    public LocalDateTime landsAt() {
        return arrivalAt.plusMinutes(delayMinutes);
    }

    /** 편 하나를 글로 적을 때. ZX101 2027-01-05처럼 된다. */
    public String label() {
        return flightNo + " " + departureAt.toLocalDate();
    }
}
