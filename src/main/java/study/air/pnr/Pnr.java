package study.air.pnr;

import java.time.LocalDateTime;
import java.util.List;

import study.air.fare.FareItem;
import study.air.fare.PassengerType;
import study.air.flight.SeatClass;

/** 예약 기록. total과 fare는 예약할 때 매겨 저장한 값이고, 대기 예약에는 아직 없다. refunded는 무효나 환불로 돌려준 돈이다. */
public record Pnr(String locator, Status status, Closing cancelReason, String contactPhone, String ticketingOption,
                  LocalDateTime ticketingLimit, Long total, long refunded, List<Segment> segments, List<Passenger> passengers,
                  List<FareItem> fare, List<Ticket> tickets) {

    /** 대기, 좌석만 잡음, 결제하는 중, 발권함, 취소함. */
    public enum Status {
        WAITLISTED, HELD, TICKETING, TICKETED, CANCELLED
    }

    /** 예약을 닫은 까닭: 손님 요청, 발권 시한, 무효, 환불. */
    public enum Closing {
        REQUEST, TIME_LIMIT, VOID, REFUND
    }

    public record Segment(int segmentNo, long flightId, String flightNo, String origin, String destination,
                          LocalDateTime departureAt, LocalDateTime arrivalAt, String bookingClass, int seats) {
        public SeatClass seat() {
            return new SeatClass(flightId, bookingClass);
        }
    }

    public record Passenger(int passengerNo, PassengerType type, String lastName, String firstName, Integer associatedAdultNo) {
    }

    public record Ticket(String ticketNo, int passengerNo, String status, String originalNo, LocalDateTime issuedAt,
                         List<Coupon> coupons) {
    }

    /** 항공권 안의 구간 한 장. */
    public record Coupon(int couponNo, int segmentNo, String flightNo, LocalDateTime departureAt, String bookingClass, String status) {
    }

    /** pnr 테이블 한 줄. */
    public record Row(long id, String locator, Status status, Closing cancelReason, String contactPhone, String ticketingOption,
                      LocalDateTime ticketingLimit) {
    }
}
