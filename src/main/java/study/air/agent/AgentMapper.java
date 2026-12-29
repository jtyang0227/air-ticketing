package study.air.agent;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import study.air.flight.SeatClass;

@Mapper
interface AgentMapper {
    record ProposalRow(long id, Proposals.Action action, String locator, Integer segmentNo, Long flightId, String bookingClass, long amount) {
        SeatClass to() {
            return new SeatClass(flightId, bookingClass);
        }

        /** 손님이 돈을 더 내는 일인지. */
        boolean charges() {
            return amount > 0 && (action == Proposals.Action.ISSUE || action == Proposals.Action.REISSUE);
        }
    }

    @Insert("""
            INSERT INTO agent_step (conversation, tool, arguments, outcome, millis, created_at)
            VALUES (#{conversation}, #{tool}, #{arguments}, #{outcome}, #{millis}, #{now})""")
    void addStep(@Param("conversation") String conversation, @Param("tool") String tool, @Param("arguments") String arguments,
                 @Param("outcome") String outcome, @Param("millis") long millis, @Param("now") LocalDateTime now);

    @Insert("""
            INSERT INTO agent_proposal (conversation, action, pnr_id, segment_no, flight_id, booking_class, amount, token_hash, created_at, expires_at)
            SELECT #{conversation}, #{action}, id, #{segmentNo,jdbcType=NUMERIC}, #{flightId,jdbcType=NUMERIC}, #{bookingClass,jdbcType=CHAR},
                   #{amount}, #{tokenHash}, #{now}, #{expiresAt} FROM pnr WHERE locator = #{locator}""")
    void propose(@Param("conversation") String conversation, @Param("action") Proposals.Action action, @Param("locator") String locator,
                 @Param("segmentNo") Integer segmentNo, @Param("flightId") Long flightId, @Param("bookingClass") String bookingClass,
                 @Param("amount") long amount, @Param("tokenHash") String tokenHash, @Param("now") LocalDateTime now,
                 @Param("expiresAt") LocalDateTime expiresAt);

    @Select("""
            SELECT a.id, a.action, p.locator, a.segment_no, a.flight_id, a.booking_class, a.amount
              FROM agent_proposal a JOIN pnr p ON p.id = a.pnr_id
             WHERE a.conversation = #{conversation} AND a.token_hash = #{tokenHash}""")
    ProposalRow find(@Param("conversation") String conversation, @Param("tokenHash") String tokenHash);

    /** 확인 표를 쓴다. 두 번 눌러도 한 번만 1이 나온다. */
    @Update("UPDATE agent_proposal SET used_at = #{now} WHERE id = #{id} AND used_at IS NULL AND expires_at >= #{now}")
    int use(@Param("id") long id, @Param("now") LocalDateTime now);
}
