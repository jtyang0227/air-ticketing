package study.air.flight;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface FlightMapper {
    List<Availability.Row> search(@Param("origin") String origin, @Param("destination") String destination,
                                  @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                  @Param("seats") int seats);

    Flight find(long id);

    /** 남은 좌석이 충분할 때만 줄인다. 바뀐 줄이 0이면 좌석이 모자라거나 없는 등급이다. */
    int takeSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    int returnSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    int addFlight(@Param("flightNo") String flightNo, @Param("origin") String origin, @Param("destination") String destination,
                  @Param("departureAt") LocalDateTime departureAt, @Param("arrivalAt") LocalDateTime arrivalAt);

    long findId(@Param("flightNo") String flightNo, @Param("departureAt") LocalDateTime departureAt);

    void addInventory(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    int available(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass);
}
