import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 고치기 전과 뒤의 쿼리를 번갈아 재서 걸린 시간의 중간값, 읽은 블록 수, 실제 실행 계획을 보여 준다.
 * 1년 치 데이터(load/big-data.sql)를 넣은 air_load에서만 돌린다.
 *   java -cp ~/.m2/repository/com/oracle/database/jdbc/ojdbc11/<버전>/ojdbc11-<버전>.jar load/SlowQueries.java [settlement|sales|limit|shelf|unanswered|board|trouble|departed]
 * board는 직원의 운항 화면, trouble은 결항을 겪은 손님의 내 예약 화면이다. 둘은 load/Storm.java로 결항을 만들어 둔 다음에 잰다. board는 결항이 가장 많은 날을 읽는다.
 * departed는 떠난 편을 마무리하려고 찾는 쿼리, shelf는 검색 진열대가 1초마다 돌리는 쿼리다.
 */
class SlowQueries {
    /** prepare는 재기 전에 한 번 돌리는 준비다. 뒤에 만든 인덱스를 앞 쿼리가 쓰지 못하게 가릴 때 쓴다. */
    record Query(String name, String sql, int runs, String... prepare) {
    }

    static final String DAY = "(trunc(sysdate) - 4)";

    static final Query[] SETTLEMENT = {
            new Query("1. 두 장부를 통째로 잇고 날짜로 거르기", """
                    SELECT NVL(p.id, g.order_no) AS order_no, p.status, p.amount AS ours, g.amount AS company
                      FROM payment p FULL OUTER JOIN pg_transaction g ON g.order_no = p.id
                     WHERE (TRUNC(p.finished_at) = %1$s OR TRUNC(g.done_at) = %1$s)
                       AND (p.id IS NULL OR g.order_no IS NULL OR p.status <> 'DONE' OR p.amount <> g.amount)""".formatted(DAY), 3,
                    "ALTER INDEX payment_finished_ix INVISIBLE", "ALTER INDEX pg_transaction_done_ix INVISIBLE"),
            new Query("2. TRUNC만 벗기고 날짜 인덱스를 준 것", """
                    SELECT NVL(p.id, g.order_no) AS order_no, p.status, p.amount AS ours, g.amount AS company
                      FROM payment p FULL OUTER JOIN pg_transaction g ON g.order_no = p.id
                     WHERE ((p.finished_at >= %1$s AND p.finished_at < %1$s + 1) OR (g.done_at >= %1$s AND g.done_at < %1$s + 1))
                       AND (p.id IS NULL OR g.order_no IS NULL OR p.status <> 'DONE' OR p.amount <> g.amount)""".formatted(DAY), 3,
                    "ALTER INDEX payment_finished_ix VISIBLE", "ALTER INDEX pg_transaction_done_ix VISIBLE"),
            new Query("3. 그날 줄만 각각 읽어 쌓고, 다른 것만 자세히 찾기", """
                    WITH that_day AS (
                      SELECT id AS order_no, type, amount AS ours, 0 AS company FROM payment
                       WHERE status = 'DONE' AND finished_at >= %1$s AND finished_at < %1$s + 1
                       UNION ALL
                      SELECT order_no, type, 0, amount FROM pg_transaction
                       WHERE done_at >= %1$s AND done_at < %1$s + 1
                    ), different AS (
                      SELECT order_no FROM that_day GROUP BY order_no HAVING SUM(ours) <> SUM(company) OR MIN(type) <> MAX(type)
                    )
                    SELECT d.order_no, p.status, p.amount AS ours, g.amount AS company
                      FROM different d LEFT JOIN payment p ON p.id = d.order_no LEFT JOIN pg_transaction g ON g.order_no = d.order_no""".formatted(DAY), 5)};

    static final String PAID = "SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END)";

    static final Query[] SALES = {
            new Query("1. 예약마다 받은 돈을 모두 더해 두고 잇기", """
                    SELECT s.pnr_id, r.locator, NVL(p.paid, 0) AS paid, s.sold
                      FROM (SELECT pnr_id, SUM(amount) AS sold FROM sales_entry
                             WHERE pnr_id IN (SELECT pnr_id FROM sales_entry WHERE business_date = %1$s) GROUP BY pnr_id) s
                      JOIN pnr r ON r.id = s.pnr_id
                      LEFT JOIN (SELECT pnr_id, %2$s AS paid FROM payment
                                  WHERE status = 'DONE' OR (type = 'CANCEL' AND status <> 'FAILED') GROUP BY pnr_id) p ON p.pnr_id = s.pnr_id
                     WHERE NVL(p.paid, 0) <> s.sold""".formatted(DAY, PAID), 3),
            new Query("2. 그날 움직인 예약만 골라 잇기", """
                    WITH that_day AS (SELECT DISTINCT pnr_id FROM sales_entry WHERE business_date = %1$s)
                    SELECT r.locator, x.paid, x.sold
                      FROM (SELECT pnr_id, SUM(sold) AS sold, SUM(paid) AS paid FROM (
                              SELECT s.pnr_id, s.amount AS sold, 0 AS paid FROM that_day d JOIN sales_entry s ON s.pnr_id = d.pnr_id
                               UNION ALL
                              SELECT p.pnr_id, 0, CASE p.type WHEN 'APPROVE' THEN p.amount ELSE -p.amount END FROM that_day d JOIN payment p ON p.pnr_id = d.pnr_id
                               WHERE p.status = 'DONE' OR (p.type = 'CANCEL' AND p.status <> 'FAILED'))
                             GROUP BY pnr_id HAVING SUM(sold) <> SUM(paid)) x
                      JOIN pnr r ON r.id = x.pnr_id""".formatted(DAY), 3),
            new Query("3. 그날 줄에서 후보를 고르고, 후보만 처음부터 더하기", """
                    WITH that_day AS (
                      SELECT pnr_id, amount AS sold, 0 AS paid FROM sales_entry WHERE business_date = %1$s
                       UNION ALL
                      SELECT pnr_id, 0, CASE type WHEN 'APPROVE' THEN amount ELSE -amount END FROM payment
                       WHERE status = 'DONE' AND finished_at >= %1$s AND finished_at < %1$s + 1
                    ), different AS (SELECT pnr_id FROM that_day GROUP BY pnr_id HAVING SUM(sold) <> SUM(paid))
                    SELECT * FROM (
                      SELECT d.pnr_id, r.locator,
                             (SELECT NVL(%2$s, 0) FROM payment WHERE pnr_id = d.pnr_id AND (status = 'DONE' OR (type = 'CANCEL' AND status <> 'FAILED'))) AS paid,
                             (SELECT NVL(SUM(amount), 0) FROM sales_entry WHERE pnr_id = d.pnr_id) AS sold
                        FROM different d JOIN pnr r ON r.id = d.pnr_id)
                     WHERE paid <> sold""".formatted(DAY, PAID), 5)};

    static final Query[] LIMIT = {
            new Query("1. 인덱스 없이", """
                    SELECT /*+ FULL(pnr) */ id FROM pnr WHERE status IN ('HELD', 'WAITLISTED') AND ticketing_limit < LOCALTIMESTAMP FETCH FIRST 500 ROWS ONLY""", 3,
                    // 지금 살아 있는 예약 3,000건을 만들고, 그 가운데 20건만 시한을 넘긴다.
                    "UPDATE pnr SET status = 'HELD', ticketing_limit = LOCALTIMESTAMP + NUMTODSINTERVAL(1, 'DAY') WHERE id IN (SELECT id FROM pnr ORDER BY id DESC FETCH FIRST 3000 ROWS ONLY)",
                    "UPDATE pnr SET ticketing_limit = LOCALTIMESTAMP - NUMTODSINTERVAL(1, 'MINUTE') WHERE id IN (SELECT id FROM pnr ORDER BY id DESC FETCH FIRST 20 ROWS ONLY)",
                    "CREATE INDEX IF NOT EXISTS pnr_plain_ix ON pnr (status, ticketing_limit)"),
            new Query("2. 상태와 시한을 묶은 보통 인덱스", """
                    SELECT /*+ INDEX(pnr pnr_plain_ix) */ id FROM pnr WHERE status IN ('HELD', 'WAITLISTED') AND ticketing_limit < LOCALTIMESTAMP FETCH FIRST 500 ROWS ONLY""", 5),
            new Query("3. 살필 예약만 담은 작은 인덱스", """
                    SELECT id FROM pnr WHERE CASE WHEN status IN ('HELD', 'WAITLISTED') THEN ticketing_limit END < LOCALTIMESTAMP FETCH FIRST 500 ROWS ONLY""", 5)};

    static final String CHANGED = """
            SELECT /*+ NO_ADAPTIVE_PLAN */ f.id, f.flight_no, f.origin, f.destination, f.departure_at, f.arrival_at, f.delay_minutes, NVL2(f.cancelled_at, 1, 0) AS cancelled,
                   i.booking_class, b.name, i.amount, i.amount + s.adult AS total, i.available, GREATEST(f.ORA_ROWSCN, i.ORA_ROWSCN, b.ORA_ROWSCN, s.scn) AS scn
              FROM flight f JOIN inventory i ON i.flight_id = f.id JOIN fare_brand b ON b.booking_class = i.booking_class
             CROSS JOIN (SELECT SUM(adult) AS adult, MAX(ORA_ROWSCN) AS scn FROM surcharge) s
             WHERE f.departure_at >= :today AND GREATEST(f.ORA_ROWSCN, i.ORA_ROWSCN, b.ORA_ROWSCN, s.scn) > %s""";

    static final Query[] SHELF = {
            new Query("1. 검색 진열대를 처음 채우기: 앞으로 떠날 편을 모두 읽기", CHANGED.formatted("0"), 3),
            new Query("2. 1초마다: 그동안 바뀐 것만 읽기", CHANGED.formatted(":scn"), 5)};

    static final String UNANSWERED_SQL = """
            SELECT id, pnr_id, type, purpose, approve_id, amount, status, card_last4, pg_no, reason FROM payment
             WHERE CASE WHEN status IN ('REQUESTED', 'UNKNOWN') THEN requested_at END < :now
             ORDER BY %s FETCH FIRST 200 ROWS ONLY""";

    static final Query[] UNANSWERED = {
            new Query("1. 답을 받지 못한 결제를 번호 순서로", UNANSWERED_SQL.formatted("id"), 3),
            new Query("2. 인덱스에 적힌 때의 순서로", UNANSWERED_SQL.formatted("CASE WHEN status IN ('REQUESTED', 'UNKNOWN') THEN requested_at END"), 5)};

    static final String LEFT = """
            (p.status IN ('HELD', 'TICKETED', 'TICKETING') OR (d.kind = 'CANCEL' AND p.status = 'WAITLISTED'))
                                     AND NOT EXISTS (SELECT 1 FROM disruption_pnr h WHERE h.disruption_id = d.id AND h.pnr_id = p.id)
                                     AND (d.kind = 'CANCEL' OR d.delay_minutes >= 30
                                          OR EXISTS (SELECT 1 FROM disruption_pnr h JOIN disruption o ON o.id = h.disruption_id WHERE o.flight_id = d.flight_id AND h.pnr_id = p.id))""";
    static final String OUTCOMES = """
            COUNT(CASE outcome WHEN 'MOVED' THEN 1 END) AS moved, COUNT(CASE outcome WHEN 'CHOICE' THEN 1 END) AS choice,
                                         COUNT(CASE outcome WHEN 'CLOSED' THEN 1 END) AS closed, COUNT(CASE outcome WHEN 'TOLD' THEN 1 END) AS told""";

    static final Query[] BOARD = {
            new Query("1. 편 목록: 지금까지의 결항을 모두 모아 그날 편에 잇기", """
                    SELECT f.id, f.flight_no, f.origin, f.destination, f.departure_at, f.delay_minutes, NVL2(f.cancelled_at, 1, 0) AS cancelled, d.reason,
                           (SELECT NVL(SUM(s.seats), 0) FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id
                             WHERE s.flight_id = f.id AND p.status IN ('HELD', 'TICKETING', 'TICKETED')) AS booked,
                           (SELECT COUNT(*) FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id WHERE s.flight_id = d.flight_id AND %s) AS remaining,
                           o.moved, o.choice, o.closed, o.told
                      FROM flight f
                      LEFT JOIN (SELECT * FROM disruption WHERE id IN (SELECT MAX(id) FROM disruption GROUP BY flight_id)) d ON d.flight_id = f.id
                      LEFT JOIN (SELECT disruption_id, %s FROM disruption_pnr GROUP BY disruption_id) o ON o.disruption_id = d.id
                     WHERE f.departure_at >= :from AND f.departure_at < :to
                     ORDER BY f.departure_at, f.id""".formatted(LEFT, OUTCOMES), 3),
            new Query("2. 편 목록: 편마다 그 편의 줄만 읽기", """
                    SELECT f.id, f.flight_no, f.origin, f.destination, f.departure_at, f.delay_minutes, NVL2(f.cancelled_at, 1, 0) AS cancelled, d.reason,
                           CASE WHEN f.cancelled_at IS NULL THEN (SELECT NVL(SUM(i.capacity - i.available), 0) FROM inventory i WHERE i.flight_id = f.id) ELSE w.booked END AS booked,
                           w.remaining, o.moved, o.choice, o.closed, o.told
                      FROM flight f
                     OUTER APPLY (SELECT * FROM disruption WHERE id = (SELECT MAX(id) FROM disruption WHERE flight_id = f.id)) d
                     OUTER APPLY (SELECT NVL(SUM(CASE WHEN p.status IN ('HELD', 'TICKETING', 'TICKETED') THEN s.seats END), 0) AS booked, COUNT(CASE WHEN %s THEN 1 END) AS remaining
                                    FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id WHERE s.flight_id = d.flight_id) w
                     OUTER APPLY (SELECT %s FROM disruption_pnr WHERE disruption_id = d.id) o
                     WHERE f.departure_at >= :from AND f.departure_at < :to
                     ORDER BY f.departure_at, f.id""".formatted(LEFT, OUTCOMES), 5),
            new Query("3. 고를 손님: 순서를 옵티마이저에게 맡기기", """
                    SELECT p.locator, f.flight_no, f.departure_at, s.seats, p.contact_phone
                      FROM flight f JOIN pnr_segment s ON s.flight_id = f.id JOIN pnr p ON p.id = s.pnr_id
                     WHERE f.departure_at >= :from AND f.departure_at < :to AND f.cancelled_at IS NOT NULL AND p.status = 'TICKETED'
                       AND EXISTS (SELECT 1 FROM disruption_pnr h JOIN disruption d ON d.id = h.disruption_id WHERE d.flight_id = f.id AND h.pnr_id = p.id AND h.outcome = 'CHOICE')
                     ORDER BY f.departure_at, p.id""", 3),
            new Query("4. 고를 손님: 그날의 결항에서 시작하게 순서를 정해 주기", """
                    SELECT /*+ LEADING(f d h p s) USE_NL(d h p s) */ p.locator, f.flight_no, f.departure_at, s.seats, p.contact_phone
                      FROM flight f JOIN disruption d ON d.flight_id = f.id JOIN disruption_pnr h ON h.disruption_id = d.id
                      JOIN pnr p ON p.id = h.pnr_id JOIN pnr_segment s ON s.pnr_id = p.id AND s.flight_id = f.id
                     WHERE f.departure_at >= :from AND f.departure_at < :to AND h.outcome = 'CHOICE' AND p.status = 'TICKETED'
                     ORDER BY f.departure_at, p.id""", 5)};

    static final String TROUBLES_SQL = """
            SELECT %s d.kind, d.reason, h.segment_no, f.flight_no, f.departure_at, d.delay_minutes, h.outcome, t.flight_no, t.departure_at, n.body, n.sent_at
              FROM disruption_pnr h JOIN disruption d ON d.id = h.disruption_id JOIN notice n ON n.id = h.notice_id JOIN flight f ON f.id = d.flight_id
              LEFT JOIN flight t ON t.id = h.to_flight_id
             WHERE h.pnr_id = :pnr ORDER BY d.id DESC""";

    static final Query[] TROUBLES = {
            new Query("1. 손님이 겪은 결항: 순서를 옵티마이저에게 맡기기", TROUBLES_SQL.formatted(""), 5),
            new Query("2. 손님이 겪은 결항: 그 예약에서 시작하게 하기", TROUBLES_SQL.formatted("/*+ LEADING(h) INDEX(h disruption_pnr_pnr_ix) USE_NL(d n f t) */"), 5)};

    static final String OPEN = "CASE WHEN departed = 0 THEN flight_id END";
    static final String LEFT_NOW = "f.cancelled_at IS NULL AND f.departure_at + NUMTODSINTERVAL(f.delay_minutes, 'MINUTE') <= :now";

    static final Query[] DEPARTED = {
            new Query("1. 떠난 편: 마무리하지 않은 편에 드는지 보기", "SELECT f.id FROM flight f WHERE f.id IN (SELECT %1$s FROM boarding WHERE %1$s IS NOT NULL) AND %2$s".formatted(OPEN, LEFT_NOW), 5,
                    // 결항하지 않은 편의 항공권은 모두 탄 것으로 적고, 하루치인 120편만 아직 마무리하지 않은 것으로 둔다.
                    """
                    INSERT INTO boarding (ticket_no, coupon_no, flight_id, seat_no, sequence_no, checked_in_at, departed)
                    SELECT ticket_no, coupon_no, flight_id, (TRUNC((n - 1) / 6) + 1) || SUBSTR('ABCDEF', MOD(n - 1, 6) + 1, 1), n, LOCALTIMESTAMP, 1
                      FROM (SELECT c.ticket_no, c.coupon_no, c.flight_id, ROW_NUMBER() OVER (PARTITION BY c.flight_id ORDER BY c.ticket_no) AS n
                              FROM coupon c JOIN ticket t ON t.ticket_no = c.ticket_no JOIN flight f ON f.id = c.flight_id
                             WHERE t.status = 'ISSUED' AND f.cancelled_at IS NULL)
                     WHERE NOT EXISTS (SELECT 1 FROM boarding)""",
                    "UPDATE boarding SET departed = 1 WHERE departed = 0",
                    "UPDATE boarding SET departed = 0 WHERE flight_id IN (SELECT flight_id FROM boarding GROUP BY flight_id ORDER BY COUNT(*) DESC, flight_id FETCH FIRST 120 ROWS ONLY)"),
            new Query("2. 떠난 편: 마무리하지 않은 편을 먼저 추려 하나씩 찾아가기", """
                    SELECT /*+ NO_MERGE(b) LEADING(b) USE_NL(f) */ f.id
                      FROM (SELECT DISTINCT %1$s AS flight_id FROM boarding WHERE %1$s IS NOT NULL) b JOIN flight f ON f.id = b.flight_id
                     WHERE %2$s""".formatted(OPEN, LEFT_NOW), 5)};

    /** 결항이 가장 많은 날. */
    static LocalDateTime stormy;
    /** 결항을 겪은 예약 하나. */
    static long troubled;
    /** 지금까지 커밋한 것 가운데 진열대에 놓이는 표를 바꾼 가장 큰 번호. */
    static long seen;

    public static void main(String[] args) throws Exception {
        String what = args.length == 0 ? "settlement" : args[0];
        try (Connection c = DriverManager.getConnection("jdbc:oracle:thin:@localhost:1521/FREEPDB1", "air_load", "air_local"); Statement s = c.createStatement()) {
            s.execute("ALTER SESSION SET statistics_level = ALL");
            Query[] queries = switch (what) {
                case "sales" -> SALES;
                case "limit" -> LIMIT;
                case "shelf" -> SHELF;
                case "unanswered" -> UNANSWERED;
                case "board" -> BOARD;
                case "trouble" -> TROUBLES;
                case "departed" -> DEPARTED;
                default -> SETTLEMENT;
            };
            if (what.equals("board")) {
                try (ResultSet r = s.executeQuery("SELECT TRUNC(departure_at), COUNT(*) FROM flight WHERE cancelled_at IS NOT NULL GROUP BY TRUNC(departure_at) ORDER BY 2 DESC, 1 FETCH FIRST 1 ROW ONLY")) {
                    if (!r.next()) {
                        throw new IllegalStateException("결항한 편이 없습니다. load/Storm.java를 먼저 돌리세요.");
                    }
                    stormy = r.getObject(1, LocalDateTime.class);
                    System.out.printf("%s, 결항 %d편%n", stormy.toLocalDate(), r.getInt(2));
                }
            }
            if (what.equals("trouble")) {
                try (ResultSet r = s.executeQuery("SELECT MAX(pnr_id) FROM disruption_pnr")) {
                    r.next();
                    troubled = r.getLong(1);
                }
            }
            if (what.equals("shelf")) {
                try (ResultSet r = s.executeQuery("""
                        SELECT GREATEST((SELECT MAX(ORA_ROWSCN) FROM flight), (SELECT MAX(ORA_ROWSCN) FROM inventory),
                                        (SELECT MAX(ORA_ROWSCN) FROM fare_brand), (SELECT MAX(ORA_ROWSCN) FROM surcharge)) FROM dual""")) {
                    r.next();
                    seen = r.getLong(1);
                }
            }
            for (Query q : queries) {
                for (String sql : q.prepare()) {
                    long t = System.nanoTime();
                    s.execute(sql);
                    System.out.printf("  준비 %.0fms: %s%n", (System.nanoTime() - t) / 1e6, sql.strip().lines().findFirst().orElse(""));
                }
                run(c, q.sql());                                  // 처음 한 번은 메모리에 올리는 시간이라 버린다
                double[] ms = new double[q.runs()];
                long gets = 0;
                int rows = 0;
                for (int i = 0; i < ms.length; i++) {
                    long before = gets(c);
                    long t = System.nanoTime();
                    rows = run(c, q.sql());
                    ms[i] = (System.nanoTime() - t) / 1e6;
                    gets = gets(c) - before;
                }
                Arrays.sort(ms);
                System.out.printf("%n%s%n  중간 %.1fms (가장 빠름 %.1f, 가장 느림 %.1f), 읽은 블록 %,d개, 결과 %d줄%n", q.name(), ms[ms.length / 2], ms[0], ms[ms.length - 1], gets, rows);
                run(c, q.sql());
                plan(c);
            }
            if (what.equals("limit")) {
                try (ResultSet r = s.executeQuery("SELECT segment_name, bytes / 1024 FROM user_segments WHERE segment_name IN ('PNR_PLAIN_IX', 'PNR_LIMIT_IX', 'PNR')")) {
                    while (r.next()) {
                        System.out.printf("%s %,dKB%n", r.getString(1), r.getLong(2));
                    }
                }
            }
        }
    }

    /** :now 같은 값은 앱처럼 따로 넘긴다. 문장에 적어 넣으면 옵티마이저가 그 값을 보고 앱에서와 다른 계획을 고르기도 한다. */
    static int run(Connection c, String sql) throws SQLException {
        List<Object> values = new ArrayList<>();
        String text = Pattern.compile(":(now|today|from|to|pnr|scn)\\b").matcher(sql).replaceAll(m -> {
            values.add(switch (m.group(1)) {
                case "from" -> stormy;
                case "to" -> stormy.plusDays(1);
                case "pnr" -> troubled;
                case "scn" -> seen;
                case "today" -> LocalDate.now().atStartOfDay();
                default -> LocalDateTime.now().minusMinutes(1);
            });
            return "?";
        });
        try (PreparedStatement p = c.prepareStatement(text)) {
            for (int i = 0; i < values.size(); i++) {
                p.setObject(i + 1, values.get(i));
            }
            try (ResultSet r = p.executeQuery()) {
                int n = 0;
                while (r.next()) {
                    n++;
                }
                return n;
            }
        }
    }

    static long gets(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(
                "SELECT value FROM v$mystat m JOIN v$statname n ON n.statistic# = m.statistic# WHERE n.name = 'session logical reads'")) {
            r.next();
            return r.getLong(1);
        }
    }

    static void plan(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_CURSOR(NULL, NULL, 'ALLSTATS LAST -PREDICATE -NOTE'))")) {
            boolean table = false;
            while (r.next()) {
                String line = r.getString(1);
                table |= line.startsWith("Plan hash value");
                if (table && !line.isBlank()) {
                    System.out.println("    " + line);
                }
            }
        }
    }
}
