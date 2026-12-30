package study.air.pnr;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

import study.air.fare.FareItem;
import study.air.fare.PassengerType;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;

/** 예약 기록. total과 fare는 예약할 때 매겨 저장한 값이고, 대기 예약에는 아직 없다. refunded는 무효나 환불로 돌려준 돈이다. */
public record Pnr(String locator, Status status, Closing cancelReason, String contactPhone, String ticketingOption,
                  LocalDateTime ticketingLimit, Long total, long refunded, List<Segment> segments, List<Passenger> passengers,
                  List<FareItem> fare, List<Ticket> tickets, List<Extra> extras, List<Trouble> troubles) {

    /** 대기, 좌석만 잡음, 결제하는 중, 발권함, 취소함. */
    public enum Status {
        WAITLISTED, HELD, TICKETING, TICKETED, CANCELLED
    }

    /** 예약을 닫은 까닭: 손님 요청, 발권 시한, 무효, 환불, 결항. */
    public enum Closing {
        REQUEST, TIME_LIMIT, VOID, REFUND, DISRUPTION
    }

    /** waived면 결항이나 지연 때문에 수수료 없이 한 번 바꾸거나 낸 돈을 모두 돌려받을 수 있다. */
    public record Segment(int segmentNo, long flightId, String flightNo, String aircraft, String origin, String destination,
                          LocalDateTime departureAt, LocalDateTime arrivalAt, int delayMinutes, boolean cancelled,
                          String bookingClass, int seats, boolean waived) {
        public SeatClass seat() {
            return new SeatClass(flightId, bookingClass);
        }

        public LocalDateTime leavesAt() {
            return departureAt.plusMinutes(delayMinutes);
        }

        public LocalDateTime landsAt() {
            return arrivalAt.plusMinutes(delayMinutes);
        }

        @JsonProperty
        public LocalDateTime checkInFrom() {
            return departureAt.minus(FlightService.CHECK_IN_OPENS);
        }

        @JsonProperty
        public LocalDateTime checkInUntil() {
            return leavesAt().minus(FlightService.CHECK_IN_CLOSES);
        }
    }

    /** 이 예약에 생긴 결항이나 지연. movedTo는 옮겨 준 편이고, 옮기지 않았으면 비어 있다. message는 손님에게 보내는 문자이고, toldAt은 보낸 때다. */
    public record Trouble(String kind, String reason, int segmentNo, String flightNo, LocalDateTime departureAt, int delayMinutes,
                          String outcome, String movedTo, LocalDateTime movedDepartureAt, String message, LocalDateTime toldAt) {
    }

    public record Passenger(int passengerNo, PassengerType type, String lastName, String firstName, Integer associatedAdultNo) {
    }

    public record Ticket(String ticketNo, int passengerNo, String status, String originalNo, LocalDateTime issuedAt,
                         List<Coupon> coupons) {
    }

    /** 항공권 안의 구간 한 장. seatNo는 탑승 수속을 하고 받은 자리다. */
    public record Coupon(int couponNo, int segmentNo, String flightNo, LocalDateTime departureAt, String bookingClass, String status, String seatNo) {
    }

    /** 따로 산 부가서비스 한 건. 항공권처럼 번호(docNo)가 있다. 위탁 수하물(BAG)이면 kg을, 자리(SEAT)면 seatNo를 적는다. */
    public record Extra(String docNo, int passengerNo, int segmentNo, String kind, Integer kg, String seatNo, long amount) {
    }

    /** pnr 테이블 한 줄. */
    public record Row(long id, String locator, Status status, Closing cancelReason, String contactPhone, String ticketingOption,
                      LocalDateTime ticketingLimit) {
    }
}
