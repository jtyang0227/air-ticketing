package study.air.pnr;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.flight.SeatClass;

@Mapper
public interface PnrMapper {
    record TicketRow(String ticketNo, int passengerNo, String status, String originalNo, LocalDateTime issuedAt) {
    }

    record CouponRow(String ticketNo, int couponNo, int segmentNo, String flightNo, LocalDateTime departureAt, String bookingClass, String status,
                     String seatNo) {
        Pnr.Coupon coupon() {
            return new Pnr.Coupon(couponNo, segmentNo, flightNo, departureAt, bookingClass, status, seatNo);
        }
    }

    void insert(@Param("locator") String locator, @Param("status") Pnr.Status status, @Param("contactPhone") String contactPhone,
                @Param("option") String option, @Param("limit") LocalDateTime limit, @Param("key") String idempotencyKey,
                @Param("now") LocalDateTime now);

    void insertPassenger(@Param("pnrId") long pnrId, @Param("no") int no, @Param("p") BookingRequest.Passenger passenger);

    void insertSegment(@Param("pnrId") long pnrId, @Param("no") int no, @Param("seat") SeatClass seat, @Param("seats") int seats);

    Pnr.Row find(String locator);

    Pnr.Row findByKey(String idempotencyKey);

    Pnr.Row get(long id);

    /** 같은 예약을 동시에 바꾸지 못하게 줄을 잠그고 읽는다. */
    Pnr.Row findForUpdate(String locator);

    Pnr.Row lock(long id);

    /** 다른 사람이 잠그고 있으면 기다리지 않고 빈 값을 돌려준다. */
    Pnr.Row lockIfFree(long id);

    List<Pnr.Segment> segments(long pnrId);

    /** 나중에 생긴 것부터. */
    List<Pnr.Trouble> troubles(long pnrId);

    List<Pnr.Passenger> passengers(long pnrId);

    List<TicketRow> tickets(long pnrId);

    /** 지금 가지고 있는 부가서비스. 돌려준 것은 빠진다. */
    List<Pnr.Extra> extras(long pnrId);

    long refunded(long pnrId);

    List<CouponRow> coupons(long pnrId);

    void setStatus(@Param("id") long id, @Param("status") Pnr.Status status);

    void setLimit(@Param("id") long id, @Param("limit") LocalDateTime limit, @Param("option") String option);

    /** 대기 예약을 좌석을 잡은 예약으로 바꾼다. */
    void confirm(@Param("id") long id, @Param("limit") LocalDateTime limit);

    void changeSegment(@Param("id") long id, @Param("no") int no, @Param("to") SeatClass to);

    /** 이 예약에서 아직 떠나지 않은 구간과 결항한 구간을 모두 수수료 없이 바꾸거나 돌려받을 수 있게 한다. */
    void waive(@Param("id") long id, @Param("now") LocalDateTime now);

    void close(@Param("id") long id, @Param("reason") Pnr.Closing reason, @Param("now") LocalDateTime now);

    /** 이 좌석을 기다리는 예약을 먼저 온 순서로. */
    List<Long> waiting(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass);

    /** 좌석이 남았는데 기다리는 손님도 있는 등급. 대기를 넣는 순간과 취소가 엇갈렸을 때 생긴다. */
    List<SeatClass> openSeatsWithWaiting();

    List<Long> overdue(@Param("now") LocalDateTime now);
}
