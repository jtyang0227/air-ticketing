package study.air.flight;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 검색 결과 한 편. aircraft는 기종이다. */
public record Availability(long flightId, String flightNo, String origin, String destination,
                           LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, String aircraft, List<ClassSeats> classes) {
    /**
     * total은 어른 한 명의 운임에 세금과 수수료를 더한 값이다. bookableSeats는 실제로 더 남아 있어도 9까지만 보여 준다.
     * waitlist가 참이면 좌석이 모자라 대기만 받을 수 있다. sale이 있으면 특가에 걸린 좌석이라 줄을 서야 산다.
     */
    public record ClassSeats(String bookingClass, String brand, long fare, long total, int bookableSeats, boolean waitlist,
                             @JsonInclude(JsonInclude.Include.NON_NULL) OnSale.Offer sale) {
    }

    /** DB에서 읽은 한 줄(항공편 × 등급). scn은 이 줄을 이루는 값을 마지막으로 바꾼 커밋의 번호다. */
    public record Row(long flightId, String flightNo, String origin, String destination,
                      LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, boolean cancelled, String cabin, String bookingClass, String brand,
                      long fare, long total, int available, long scn) {
        boolean onSale(LocalDateTime open) {
            return !cancelled && !departureAt.isBefore(open);
        }
    }
}
