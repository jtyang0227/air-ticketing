import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;

/**
 * 고치기 전과 뒤의 쿼리를 번갈아 재서 걸린 시간의 중간값, 읽은 블록 수, 실제 실행 계획을 보여 준다.
 * 1년 치 데이터(load/big-data.sql)를 넣은 air_load에서만 돌린다.
 *   java -cp ~/.m2/repository/com/oracle/database/jdbc/ojdbc11/<버전>/ojdbc11-<버전>.jar load/SlowQueries.java [settlement|sales|limit|calendar]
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

    static final Query[] CALENDAR = {
            new Query("1. 항공편과 좌석을 그때그때 모으기(노선 하나, 31일)", """
                    SELECT TRUNC(f.departure_at) AS d, i.booking_class, MIN(i.amount) AS amount, SUM(i.available) AS seats
                      FROM flight f JOIN inventory i ON i.flight_id = f.id
                     WHERE f.origin = 'GMP' AND f.destination = 'CJU' AND f.departure_at >= SYSDATE AND f.departure_at < TRUNC(SYSDATE) + 31 AND i.available > 0
                     GROUP BY TRUNC(f.departure_at), i.booking_class""", 5,
                    "DELETE FROM lowest_fare", """
                    INSERT INTO lowest_fare (origin, destination, departure_date, booking_class, amount, seats, updated_at)
                    SELECT f.origin, f.destination, TRUNC(f.departure_at), i.booking_class, MIN(i.amount), SUM(i.available), LOCALTIMESTAMP
                      FROM flight f JOIN inventory i ON i.flight_id = f.id
                     WHERE f.departure_at > SYSDATE AND i.available > 0
                     GROUP BY f.origin, f.destination, TRUNC(f.departure_at), i.booking_class"""),
            new Query("2. 요약 표에서 읽기", """
                    SELECT departure_date, booking_class, amount, seats FROM lowest_fare
                     WHERE origin = 'GMP' AND destination = 'CJU' AND departure_date >= TRUNC(SYSDATE) AND departure_date < TRUNC(SYSDATE) + 31""", 5)};

    public static void main(String[] args) throws Exception {
        String what = args.length == 0 ? "settlement" : args[0];
        try (Connection c = DriverManager.getConnection("jdbc:oracle:thin:@localhost:1521/FREEPDB1", "air_load", "air_local"); Statement s = c.createStatement()) {
            s.execute("ALTER SESSION SET statistics_level = ALL");
            Query[] queries = switch (what) {
                case "sales" -> SALES;
                case "limit" -> LIMIT;
                case "calendar" -> CALENDAR;
                default -> SETTLEMENT;
            };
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

    static int run(Connection c, String sql) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql); ResultSet r = p.executeQuery()) {
            int n = 0;
            while (r.next()) {
                n++;
            }
            return n;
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
