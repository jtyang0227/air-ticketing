package study.air.flight;

/** 항공편 하나의 한 등급. 좌석과 운임을 세는 단위다. */
public record SeatClass(long flightId, String bookingClass) {
}
