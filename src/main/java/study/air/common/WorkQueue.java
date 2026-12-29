package study.air.common;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.dao.DuplicateKeyException;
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
        @Insert("INSERT INTO work_queue (kind, pnr_id, note, created_at) VALUES (#{kind}, #{pnrId,jdbcType=NUMERIC}, #{note}, #{now})")
        void add(@Param("kind") Kind kind, @Param("pnrId") Long pnrId, @Param("note") String note, @Param("now") LocalDateTime now);

        @Select("""
                SELECT w.id, w.kind, p.locator, w.note, w.created_at
                  FROM work_queue w LEFT JOIN pnr p ON p.id = w.pnr_id
                 WHERE w.closed_at IS NULL ORDER BY w.id DESC FETCH FIRST 100 ROWS ONLY""")
        List<Item> open();

        @Update("UPDATE work_queue SET closed_at = #{now} WHERE id = #{id} AND closed_at IS NULL")
        void close(@Param("id") long id, @Param("now") LocalDateTime now);

        /** 조건을 인덱스(work_queue_open_ux)와 똑같이 적어야 인덱스를 쓴다. */
        @Update("UPDATE work_queue SET closed_at = #{now} WHERE CASE WHEN closed_at IS NULL THEN note END = #{note}")
        void done(@Param("note") String note, @Param("now") LocalDateTime now);

        @Update("UPDATE work_queue SET closed_at = #{now} WHERE CASE WHEN closed_at IS NULL THEN note END LIKE #{start} || '%'")
        void doneAll(@Param("start") String start, @Param("now") LocalDateTime now);
    }

    private final Items items;
    private final Clock clock;

    WorkQueue(Items items, Clock clock) {
        this.items = items;
        this.clock = clock;
    }

    /** 예약과 상관없는 일이면 pnrId를 비운다. */
    public void add(Kind kind, Long pnrId, String note) {
        try {
            items.add(kind, pnrId, note, LocalDateTime.now(clock));
        } catch (DuplicateKeyException e) {
            // 같은 일이 이미 올라가 있다. 다른 서버가 같은 순간에 올렸어도 여기로 온다.
        }
    }

    /** 직원이 처리했다. 기계가 계속 다시 해 보는 일은 풀릴 때까지 다시 올라온다. */
    public void close(long id) {
        items.close(id, LocalDateTime.now(clock));
    }

    /** 올려 두었던 일을 기계가 뒤늦게 끝냈다. */
    public void done(String note) {
        items.done(note, LocalDateTime.now(clock));
    }

    /** 이렇게 시작하는 일이 모두 풀렸다. */
    public void doneAll(String start) {
        items.doneAll(start, LocalDateTime.now(clock));
    }

    public List<Item> open() {
        return items.open();
    }
}
