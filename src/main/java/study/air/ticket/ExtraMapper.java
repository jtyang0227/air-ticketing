package study.air.ticket;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.fare.FareItem;

@Mapper
interface ExtraMapper {
    /** 표에 적힌 한 건. PENDING은 결제하는 중, FAILED는 결제가 되지 않은 것이다. */
    record Row(String docNo, int segmentNo, long amount, String status) {
    }

    /** 결제하는 동안 잡아 둔다. 자리는 이때부터 다른 손님이 고를 수 없다. */
    void hold(@Param("pnrId") long pnrId, @Param("item") Extras.Item item, @Param("paymentId") long paymentId);

    /** 이 결제로 사려던 것이 있는 구간. */
    List<Integer> heldSegments(@Param("pnrId") long pnrId, @Param("paymentId") long paymentId);

    void issue(@Param("pnrId") long pnrId, @Param("paymentId") long paymentId, @Param("now") LocalDateTime now);

    void fail(@Param("pnrId") long pnrId, @Param("paymentId") long paymentId);

    Row find(@Param("pnrId") long pnrId, @Param("docNo") String docNo);

    void giveBack(@Param("docNo") String docNo, @Param("now") LocalDateTime now);

    /** 지금 가지고 있는 것을 저장할 값의 줄로 바꾼 것. 한 승객이 한 구간에 산 수하물은 더해서 한 줄이다. */
    List<FareItem> lines(long pnrId);

    /** 이 구간들의 것을 모두. */
    void giveBackAll(@Param("pnrId") long pnrId, @Param("segmentNos") List<Integer> segmentNos, @Param("now") LocalDateTime now);

    /** 편을 바꾸면 그 편에 있던 자리만 돌려준다. 수하물은 손님을 따라간다. */
    void leaveSeats(@Param("pnrId") long pnrId, @Param("segmentNo") int segmentNo, @Param("now") LocalDateTime now);
}
