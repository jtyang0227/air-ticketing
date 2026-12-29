package study.air.settlement;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SettlementMapper {
    /** 주문번호 하나를 두 장부에서 나란히 읽은 것. 없는 쪽은 비어 있다. */
    record Pair(long orderNo, String locator, String ourStatus, Long ours, LocalDateTime ourTime, Long company, LocalDateTime companyTime) {
    }

    record Unsold(long pnrId, String locator, long paid, long sold) {
    }

    record Unused(long pnrId, String locator, long held, long unused) {
    }

    /** 닫은 하루와 그날까지 맡아 둔 돈. */
    record Closing(LocalDate businessDate, long held) {
    }

    Settlement.Total paid(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    Settlement.Total company(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<Settlement.Sold> sold(@Param("from") LocalDateTime from);

    /** 그날 두 장부의 금액이 맞지 않는 주문번호. */
    List<Pair> different(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 그날 돈이나 항공권이 움직인 예약 가운데, 지금까지 받은 돈과 판 금액이 다른 것. */
    List<Unsold> salesDifferent(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 그날 매출로 넘긴 예약 가운데, 맡아 둔 돈과 아직 넘기지 않은 구간의 금액이 다른 것. */
    List<Unused> unusedDifferent(@Param("from") LocalDateTime from);

    /** 맞지 않아 닫지 못한 날의 매출을 지운다. 닫은 날에 부르면 안 된다. */
    void forget(@Param("from") LocalDateTime from);

    /** 그날 떠난 편의 승객을 한 구간씩 매출로 넘긴다. */
    int earnDeparted(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("airportFee") String airportFee, @Param("now") LocalDateTime now);

    /** 그날 환불한 예약에서 돌려주지 않은 돈을 매출로 넘긴다. */
    int earnRefunded(@Param("from") LocalDateTime from, @Param("now") LocalDateTime now);

    List<Settlement.Earned> earned(@Param("from") LocalDateTime from);

    /** from부터 to 앞까지 맡아 둔 돈이 얼마나 늘었는지. */
    long moved(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    void lockClosings();

    /** to보다 앞에 닫은 날 가운데 가장 나중 날. 없으면 null이다. */
    Closing closingBefore(@Param("to") LocalDateTime to);

    /** 하루는 차례로 닫으므로, 그 뒤의 날을 닫았으면 이날도 닫힌 것이다. 열려 있으면 null이다. */
    LocalDateTime closedAt(@Param("from") LocalDateTime from);

    /** 다음에 닫을 날. 닫은 날이 없으면 항공권을 처음 판 날이고, 판 적도 없으면 null이다. */
    LocalDate nextToClose();

    void insertClosing(@Param("from") LocalDateTime from, @Param("held") long held, @Param("now") LocalDateTime now);
}
