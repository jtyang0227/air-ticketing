package study.air.boarding;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface BoardingMapper {
    /** 이 예약에서 이 편에 탈 사람. 살아 있는 항공권만 본다. */
    List<Traveller> party(@Param("pnrId") long pnrId, @Param("flightId") long flightId);

    int capacity(long flightId);

    /** 이미 앉은 자리와 미리 팔린 자리. */
    List<String> taken(long flightId);

    /** 이 편에서 지금까지 나간 가장 큰 순번. */
    int lastSequence(long flightId);

    void sit(@Param("flightId") long flightId, @Param("who") Traveller who, @Param("seatNo") String seatNo, @Param("sequenceNo") int sequenceNo,
             @Param("now") LocalDateTime now);

    void leave(Traveller who);

    void mark(@Param("who") Traveller who, @Param("status") String status);

    void boarded(@Param("who") Traveller who, @Param("now") LocalDateTime now);

    /** 이 예약의 수속과 탑승을 없던 일로 한다. 두 문장을 이 순서로 함께 부른다. */
    void reopen(@Param("pnrId") long pnrId, @Param("flightId") long flightId);

    void leaveAll(@Param("pnrId") long pnrId, @Param("flightId") long flightId);

    /** 떠났는데 아직 마무리하지 않은 편. */
    List<Long> departed(@Param("now") LocalDateTime now);

    void flown(long flightId);

    void noShow(long flightId);

    void leaveNoShow(long flightId);

    void close(long flightId);

    int ticketed(long flightId);

    List<Gate.Seat> seats(long flightId);
}
