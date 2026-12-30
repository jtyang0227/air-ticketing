package study.air.ticket;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.common.NewId;
import study.air.flight.SeatClass;

@Mapper
public interface TicketMapper {
    /** 추가 요금을 결제하는 동안의 재발행. */
    record Pending(long id, int segmentNo, long flightId, String bookingClass) {
        SeatClass to() {
            return new SeatClass(flightId, bookingClass);
        }
    }

    /** 예약에 있는 승객 모두에게 한 장씩. */
    void issue(@Param("pnrId") long pnrId, @Param("storedFareId") long storedFareId, @Param("now") LocalDateTime now);

    /** 원래 항공권 한 장을 새 번호로 바꾼 것. */
    void issueFrom(@Param("originalNo") String originalNo, @Param("storedFareId") long storedFareId, @Param("now") LocalDateTime now);

    /** 살아 있는 항공권마다 이 구간들의 쿠폰을 순서대로 만든다. */
    void openCoupons(@Param("pnrId") long pnrId, @Param("segmentNos") List<Integer> segmentNos);

    /** 살아 있는 항공권의 OPEN 쿠폰을 모두 바꾼다. 항공권 상태보다 먼저 바꿔야 한다. */
    int markCoupons(@Param("pnrId") long pnrId, @Param("status") String status);

    /** 부가서비스를 사거나 돌려주어 값이 바뀌면, 지금 쓰는 항공권이 새로 저장한 값을 가리키게 한다. */
    void restate(@Param("pnrId") long pnrId, @Param("storedFareId") long storedFareId);

    int markTickets(@Param("pnrId") long pnrId, @Param("status") String status);

    void sell(@Param("pnrId") long pnrId, @Param("kind") String kind, @Param("amount") long amount, @Param("now") LocalDateTime now);

    void insertReissue(@Param("key") NewId key, @Param("pnrId") long pnrId, @Param("segmentNo") int segmentNo, @Param("to") SeatClass to,
                       @Param("paymentId") long paymentId);

    Pending pendingReissue(long paymentId);

    void finishReissue(@Param("id") long id, @Param("status") String status);
}
