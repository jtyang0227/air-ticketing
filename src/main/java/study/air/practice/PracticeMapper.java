package study.air.practice;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface PracticeMapper {
    /** 연습용 손님의 예약 하나. people은 자리에 앉는 사람의 수다. */
    record Guest(String locator, int segmentNo, int people) {
    }

    /** 이 편의 항공권을 가진 연습용 손님. */
    List<Guest> guests(@Param("flightId") long flightId, @Param("lastName") String lastName);
}
