package study.air.flight;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface FlightMapper {
    List<Availability.Row> search(@Param("origin") String origin, @Param("destination") String destination,
                                  @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    Flight find(long id);

    /** 결항이나 지연을 두 사람이 한꺼번에 알리지 못하게 잠그고 읽는다. */
    Flight lock(long id);

    /** 남은 좌석이 충분할 때만 줄인다. 바뀐 줄이 0이면 좌석이 모자라거나 없는 등급이다. */
    int takeSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    /** 결항으로 닫힌 편이면 아무 줄도 바뀌지 않는다. */
    int returnSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats);

    void cancel(@Param("id") long id, @Param("now") LocalDateTime now);

    void closeSales(long id);

    void delay(@Param("id") long id, @Param("minutes") int minutes);

    int addFlight(@Param("flightNo") String flightNo, @Param("origin") String origin, @Param("destination") String destination,
                  @Param("departureAt") LocalDateTime departureAt, @Param("arrivalAt") LocalDateTime arrivalAt);

    long findId(@Param("flightNo") String flightNo, @Param("departureAt") LocalDateTime departureAt);

    void addInventory(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats,
                      @Param("amount") long amount);

    int available(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass);
}
