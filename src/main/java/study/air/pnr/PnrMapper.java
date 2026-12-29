package study.air.pnr;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PnrMapper {
    void insert(@Param("locator") String locator, @Param("contactPhone") String contactPhone,
                @Param("ticketingLimit") LocalDateTime ticketingLimit, @Param("now") LocalDateTime now);

    void insertPassenger(@Param("pnrId") long pnrId, @Param("no") int no, @Param("p") BookingRequest.Passenger passenger);

    void insertSegment(@Param("pnrId") long pnrId, @Param("no") int no, @Param("flightId") long flightId,
                       @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    Pnr.Row find(String locator);

    /** 같은 예약을 동시에 바꾸지 못하게 줄을 잠그고 읽는다. */
    Pnr.Row findForUpdate(String locator);

    List<Pnr.Segment> segments(long pnrId);

    List<Pnr.Passenger> passengers(long pnrId);

    List<Pnr.SeatHold> seatHolds(long pnrId);

    void cancel(@Param("id") long id, @Param("now") LocalDateTime now);
}
