package study.air.disruption;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.disruption.Disruption.Kind;
import study.air.disruption.Disruption.Outcome;
import study.air.disruption.Disruption.Reason;
import study.air.flight.SeatClass;
import study.air.pnr.Pnr;

@Mapper
interface DisruptionMapper {
    /** 옮겨 줄 수 있는 좌석. 시각은 지연까지 셈한 것이다. */
    record Seat(long flightId, String bookingClass, String flightNo, LocalDateTime leavesAt, LocalDateTime landsAt) {
        SeatClass seat() {
            return new SeatClass(flightId, bookingClass);
        }
    }

    void add(@Param("flightId") long flightId, @Param("kind") Kind kind, @Param("reason") Reason reason, @Param("minutes") int delayMinutes,
             @Param("now") LocalDateTime now);

    /** 아직 처리하지 않은 예약이 남은 결항과 지연을 출발이 이른 것부터. 편마다 가장 나중에 알린 것만 본다. since가 있으면 그 뒤에 알린 것만 찾는다. */
    List<Disruption> unfinished(@Param("now") LocalDateTime now, @Param("since") LocalDateTime since);

    /** 처리할 예약을 먼저 예약한 순서로. 결제하고 있는 예약은 결제가 끝난 다음 차례에 나온다. */
    List<Long> untouched(@Param("d") Disruption disruption);

    /** 이 편을 맡는다. 다른 서버가 맡고 있으면 빈 값을 돌려준다. 서버가 꺼지면 데이터베이스가 잠금을 풀어 준다. */
    Long lockIfFree(long id);

    boolean handled(@Param("id") long id, @Param("pnrId") long pnrId);

    void handle(@Param("id") long id, @Param("pnrId") long pnrId, @Param("segmentNo") int segmentNo, @Param("outcome") Outcome outcome,
                @Param("toFlightId") Long toFlightId, @Param("noticeId") long noticeId, @Param("now") LocalDateTime now);

    /** 같은 노선에서 일행이 함께 앉을 수 있는 좌석을 이른 편부터, 같은 편에서는 원래 등급부터. 특가 등급은 뺀다. */
    List<Seat> seatsFor(@Param("lost") Pnr.Segment lost, @Param("open") LocalDateTime open, @Param("until") LocalDateTime until);

    List<Operations.Row> day(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<Operations.Choosing> choosing(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
