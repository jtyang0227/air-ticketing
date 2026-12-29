package study.air.settlement;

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

    Settlement.Total paid(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    Settlement.Total company(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<Settlement.Sold> sold(@Param("from") LocalDateTime from);

    /** 그날 두 장부의 금액이 맞지 않는 주문번호. */
    List<Pair> different(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 그날 돈이나 항공권이 움직인 예약 가운데, 지금까지 받은 돈과 판 금액이 다른 것. */
    List<Unsold> salesDifferent(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
