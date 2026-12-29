package study.air.common;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

/** 기계가 혼자 끝내지 못해 직원이 볼 일을 모은다. */
@Component
public class WorkQueue {
    public enum Kind {
        TIME_LIMIT, WAITLIST_CONFIRMED, PAYMENT
    }

    public record Item(long id, Kind kind, String locator, String note, LocalDateTime createdAt) {
    }

    @Mapper
    interface Items {
        @Insert("""
                INSERT INTO work_queue (kind, pnr_id, note, created_at)
                SELECT #{kind}, #{pnrId,jdbcType=NUMERIC}, #{note}, #{now} FROM dual
                 WHERE NOT EXISTS (SELECT 1 FROM work_queue WHERE note = #{note} AND closed_at IS NULL)""")
        void add(@Param("kind") Kind kind, @Param("pnrId") Long pnrId, @Param("note") String note, @Param("now") LocalDateTime now);

        @Select("""
                SELECT w.id, w.kind, p.locator, w.note, w.created_at
                  FROM work_queue w LEFT JOIN pnr p ON p.id = w.pnr_id
                 WHERE w.closed_at IS NULL ORDER BY w.id DESC FETCH FIRST 100 ROWS ONLY""")
        List<Item> open();
    }

    private final Items items;
    private final Clock clock;

    WorkQueue(Items items, Clock clock) {
        this.items = items;
        this.clock = clock;
    }

    /** 같은 일이 이미 올라가 있으면 다시 올리지 않는다. 예약과 상관없는 일이면 pnrId를 비운다. */
    public void add(Kind kind, Long pnrId, String note) {
        items.add(kind, pnrId, note, LocalDateTime.now(clock));
    }

    public List<Item> open() {
        return items.open();
    }
}
