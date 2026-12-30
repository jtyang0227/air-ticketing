package study.air.flight;

import java.time.LocalDateTime;

/** 운항 조회의 한 줄. departureAt과 arrivalAt은 예정 시각이고, 지연은 delayMinutes에 따로 있다. */
public record FlightStatus(long flightId, String flightNo, String origin, String destination,
                           LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, String aircraft, State state) {
    /** 예정, 탑승 수속 중, 탑승 중, 운항 중, 도착, 결항. */
    public enum State {
        SCHEDULED, CHECK_IN, BOARDING, FLYING, ARRIVED, CANCELLED;

        /** 따로 적어 두지 않고 시각으로 정한다. 적어 두면 지연을 알릴 때마다 함께 고쳐야 하고, 하나라도 빠뜨리면 화면과 실제가 달라진다. */
        static State of(LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, boolean cancelled, LocalDateTime now) {
            LocalDateTime leaves = departureAt.plusMinutes(delayMinutes);
            if (cancelled) {
                return CANCELLED;
            }
            if (!now.isBefore(arrivalAt.plusMinutes(delayMinutes))) {
                return ARRIVED;
            }
            if (!now.isBefore(leaves)) {
                return FLYING;
            }
            if (now.isAfter(leaves.minus(FlightService.CHECK_IN_CLOSES))) {
                return BOARDING;
            }
            return now.isBefore(departureAt.minus(FlightService.CHECK_IN_OPENS)) ? SCHEDULED : CHECK_IN;
        }
    }

    static FlightStatus of(Availability.Row r, String aircraft, LocalDateTime now) {
        return new FlightStatus(r.flightId(), r.flightNo(), r.origin(), r.destination(), r.departureAt(), r.arrivalAt(), r.delayMinutes(), aircraft,
                State.of(r.departureAt(), r.arrivalAt(), r.delayMinutes(), r.cancelled(), now));
    }
}
