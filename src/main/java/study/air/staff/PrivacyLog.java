package study.air.staff;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 직원이 손님의 개인정보를 본 기록. 누가, 언제, 어디서, 누구의 정보로 무엇을 했는지 남긴다(개인정보의 안전성 확보조치 기준 제8조).
 * 넣은 줄은 우리도 고치거나 지우지 못한다(V16의 IMMUTABLE 표).
 */
@Component
public class PrivacyLog {
    /** 예약 찾기, 예약 하나 열기, 승객 명단, 탑승구 */
    public enum Work {
        FIND, OPEN, PASSENGERS, GATE
    }

    /** target은 예약번호나 편, people은 그 화면에 나온 손님의 수다. */
    public record Row(LocalDateTime at, String staff, String ip, Work work, String target, int people) {
    }

    /** 직원 한 명의 하루. busiest는 어디서든 한 시간을 잘랐을 때 예약을 가장 많이 연 수다. */
    public record Viewer(String staff, int views, int people, int busiest) {
    }

    /** more가 참이면 더 있는데 늦은 것부터 MOST줄까지만 준 것이다. */
    public record Day(List<Viewer> viewers, List<Row> rows, boolean more) {
    }

    static final int MOST = 300;
    /** 탑승구 화면은 1초마다 다시 읽는다. 읽을 때마다 적지 않고 이만큼에 한 번 적는다. */
    private static final Duration GATE = Duration.ofMinutes(10);

    private final StaffMapper staff;
    private final HttpServletRequest request;
    private final Clock clock;

    PrivacyLog(StaffMapper staff, HttpServletRequest request, Clock clock) {
        this.staff = staff;
        this.request = request;
        this.clock = clock;
    }

    /**
     * 보여 주기 전에 부른다. 적지 못하면 오류가 나서 손님의 정보도 나가지 않는다.
     * 찾은 손님이 없으면 적지 않는다. 무엇이라고 쳐서 찾았는지도 적지 않는다. 그 말이 곧 이름이나 전화번호라서, 지우지 못하는 표에 개인정보를 쌓게 된다.
     */
    public void saw(Work work, String target, int people) {
        if (people == 0) {
            return;
        }
        Staff who = (Staff) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        staff.log(who.id(), new Row(now, null, request.getRemoteAddr(), work, target, people), work == Work.GATE ? now.minus(GATE) : null);
    }

    Day day(LocalDate date) {
        LocalDateTime from = date.atStartOfDay(), to = from.plusDays(1);
        List<Row> rows = staff.seen(from, to, MOST + 1);
        return new Day(staff.viewers(from, to), rows.subList(0, Math.min(rows.size(), MOST)), rows.size() > MOST);
    }
}
