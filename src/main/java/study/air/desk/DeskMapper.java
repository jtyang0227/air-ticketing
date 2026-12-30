package study.air.desk;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.pnr.Pnr;

@Mapper
interface DeskMapper {
    /** 예약 하나의 한 구간. */
    record Row(String locator, Pnr.Status status, String name, int people, String phone, String flightNo, String origin, String destination,
               LocalDateTime departureAt, int delayMinutes, boolean cancelled) {
    }

    /** 예약에 남은 기록 한 줄. what마다 채우는 칸이 다르다(History). */
    record Trace(LocalDateTime happenedAt, String what, String kind, String state, Long amount, String note) {
    }

    /** 항공권 번호로. 없으면 null. */
    Long byTicket(String ticketNo);

    /** 숫자만 남긴 연락처로. 나중에 만든 예약부터. */
    List<Long> byPhone(@Param("digits") String digits, @Param("most") int most);

    /** 이 기간에 떠나는 편의 예약에서, 연락처의 끝자리나 승객 이름으로. 둘 가운데 하나만 준다. */
    List<Long> onDay(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("lastDigits") String lastDigits, @Param("name") String name,
                     @Param("most") int most);

    List<Row> rows(@Param("ids") List<Long> ids);

    List<Trace> traces(long pnrId);

    List<Lookup.Boarder> boarders(long flightId);

    List<FlightSheet.Line> classes(long flightId);

    /** 정원을 바꾸면 남은 좌석도 그만큼 움직인다. 잠근 뒤에만 부른다. */
    void setClass(@Param("flightId") long flightId, @Param("bookingClass") String bookingClass, @Param("capacity") int capacity, @Param("amount") long amount);

    /** 특가를 걸 만한 편. */
    List<SalePlan.Candidate> candidates(@Param("origin") String origin, @Param("destination") String destination, @Param("from") LocalDateTime from,
                                        @Param("to") LocalDateTime to, @Param("now") LocalDateTime now);

    List<SalePlan.Row> sales(@Param("most") int most);

    /** 끝나지 않은 다른 특가에 이미 걸린 편. */
    List<Long> onSale(@Param("flightIds") List<Long> flightIds, @Param("bookingClass") String bookingClass, @Param("now") LocalDateTime now);

    void closeSale(@Param("id") long id, @Param("now") LocalDateTime now);

    void dropSaleItems(long id);

    void dropSale(long id);
}
