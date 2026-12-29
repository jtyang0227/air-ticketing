package study.air.notice;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.NewId;
import study.air.notice.MessageCompany.Message;

/**
 * 손님에게 보내는 문자. 예약을 바꾸는 트랜잭션 안에서 글을 먼저 적고(add), 그 트랜잭션이 끝난 뒤에 보낸다(run).
 * 예약만 바뀌고 손님이 모르는 일도, 바뀌지 않았는데 문자만 나가는 일도 없게 하기 위해서다.
 */
@Component
public class Notices {
    @Mapper
    interface Rows {
        @Update("UPDATE notice SET try_at = NULL WHERE pnr_id = #{pnrId} AND flight_id = #{flightId} AND sent_at IS NULL")
        void dropUnsent(@Param("pnrId") long pnrId, @Param("flightId") long flightId);

        @Insert("""
                INSERT INTO notice (pnr_id, flight_id, body, created_at, try_at)
                VALUES (#{pnrId}, #{flightId}, #{body}, #{now}, #{now})""")
        @Options(useGeneratedKeys = true, keyProperty = "key.id", keyColumn = "ID")
        void add(@Param("key") NewId key, @Param("pnrId") long pnrId, @Param("flightId") long flightId, @Param("body") String body, @Param("now") LocalDateTime now);

        /** 다른 서버가 지금 고르고 있는 줄은 건너뛴다. */
        @Select("""
                SELECT id FROM notice WHERE CASE WHEN sent_at IS NULL THEN try_at END <= #{now} AND ROWNUM <= #{most}
                   FOR UPDATE SKIP LOCKED""")
        List<Long> pick(@Param("now") LocalDateTime now, @Param("most") int most);

        @Update("""
                <script>UPDATE notice SET try_at = #{until} WHERE id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach></script>""")
        void claim(@Param("ids") List<Long> ids, @Param("until") LocalDateTime until);

        @Select("""
                <script>SELECT n.id, p.contact_phone AS phone, n.body FROM notice n JOIN pnr p ON p.id = n.pnr_id WHERE n.id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach> ORDER BY n.id</script>""")
        List<Message> messages(@Param("ids") List<Long> ids);

        @Update("""
                <script>UPDATE notice SET sent_at = #{now} WHERE id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach></script>""")
        void sent(@Param("ids") List<Long> ids, @Param("now") LocalDateTime now);
    }

    private static final int BATCH = 100;
    /** 보내러 간 서버가 꺼졌다고 볼 때까지 기다리는 시간. 문자 회사를 부르는 시간 제한보다 길어야 한다. */
    private static final Duration GIVE_UP = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(Notices.class);

    private final Rows rows;
    private final MessageCompany company;
    private final TransactionTemplate tx;
    private final Clock clock;

    Notices(Rows rows, MessageCompany company, TransactionTemplate tx, Clock clock) {
        this.rows = rows;
        this.company = company;
        this.tx = tx;
        this.clock = clock;
    }

    /** 같은 편의 옛 소식을 아직 보내지 못했으면 버린다. "결항됐습니다" 뒤에 "한 시간 늦습니다"가 도착하면 안 된다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long add(long pnrId, long flightId, String body) {
        NewId key = new NewId();
        rows.dropUnsent(pnrId, flightId);
        rows.add(key, pnrId, flightId, body, LocalDateTime.now(clock));
        return key.getId();
    }

    /** 보낼 것을 골라 잠깐 맡아 두고, 트랜잭션 밖에서 보낸 다음 보냈다고 적는다. 그사이 꺼져도 30초 뒤에 다시 보내고, 문자 회사가 겹친 것을 거른다. */
    @Scheduled(fixedDelay = 2_000)
    public void run() {
        List<Message> batch;
        while (!(batch = tx.execute(s -> pick())).isEmpty()) {
            try {
                company.send(batch);
            } catch (RuntimeException e) {
                log.warn("문자 {}건을 보내지 못했습니다. {}초 뒤에 다시 보냅니다.", batch.size(), GIVE_UP.toSeconds(), e);
                continue;
            }
            rows.sent(batch.stream().map(Message::id).toList(), LocalDateTime.now(clock));
        }
    }

    private List<Message> pick() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> ids = rows.pick(now, BATCH);
        if (ids.isEmpty()) {
            return List.of();
        }
        rows.claim(ids, now.plus(GIVE_UP));
        return rows.messages(ids);
    }
}
