package study.air.flight;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface FlightMapper {
    /** 이 번호 뒤에 커밋한 변경이 있는 줄. from보다 먼저 떠난 편은 빼고, 번호가 0이면 모두 읽는다. */
    List<Availability.Row> changed(@Param("scn") long scn, @Param("from") LocalDateTime from);

    Flight find(long id);

    /** 결항이나 지연을 두 사람이 한꺼번에 알리지 못하게 잠그고 읽는다. */
    Flight lock(long id);

    /** 남은 좌석이 충분할 때만 줄인다. 0이면 좌석이 모자라거나 없는 등급이다. */
    default int takeSeats(long flightId, String bookingClass, int seats) {
        return lockSeats(flightId, bookingClass, seats).isEmpty() ? 0 : changeSeats(flightId, bookingClass, -seats);
    }

    /** 결항으로 닫힌 편이면 0이다. */
    default int returnSeats(long flightId, String bookingClass, int seats) {
        return lockSeats(flightId, bookingClass, 0).isEmpty() ? 0 : changeSeats(flightId, bookingClass, seats);
    }

    /** 이 편의 모든 등급을 더 팔지 못하게 닫는다. */
    default void closeSales(long flightId) {
        lockSeats(flightId, null, 0);
        closeSeats(flightId);
    }

    /**
     * 좌석을 바꾸기 전에 그 줄을 잠근다. UPDATE는 누가 잠근 채 둔 줄을 끝없이 기다리고, 기다릴 시간은 FOR UPDATE에만 정할 수 있다.
     * 남은 좌석이 atLeast보다 적은 줄은 기다리지 않고 빼놓는다. 등급이 없으면 그 편의 모든 등급을 잠근다.
     */
    List<Integer> lockSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("atLeast") int atLeast);

    /** 잠근 뒤에만 부른다. */
    int changeSeats(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("by") int by);

    void closeSeats(long flightId);

    void cancel(@Param("id") long id, @Param("now") LocalDateTime now);

    void delay(@Param("id") long id, @Param("minutes") int minutes);

    int addFlight(@Param("flightNo") String flightNo, @Param("origin") String origin, @Param("destination") String destination,
                  @Param("departureAt") LocalDateTime departureAt, @Param("arrivalAt") LocalDateTime arrivalAt, @Param("cabin") String cabin);

    long findId(@Param("flightNo") String flightNo, @Param("departureAt") LocalDateTime departureAt);

    void addInventory(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("seats") int seats,
                      @Param("amount") long amount);

    int available(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass);
}
