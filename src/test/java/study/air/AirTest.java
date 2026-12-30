package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import study.air.common.BookingException;
import study.air.fare.PassengerType;
import study.air.flight.FlightMapper;
import study.air.flight.Shelf;
import study.air.pnr.BookingRequest;
import study.air.settlement.SettlementService;

/** 실제 Oracle과 Redis로 돌리는 시험의 공통 도구. 시험마다 표를 비우고 시작한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(AirTest.Settings.class)
public abstract class AirTest {
    /** 등급마다의 어른 운임. */
    private static final Map<String, Long> FARE = Map.of("Y", 89_000L, "M", 62_000L, "K", 19_900L);
    /** 자식 표부터 지워야 하므로 순서가 중요하다. */
    private static final List<String> TABLES = List.of("sms_message", "disruption_pnr", "notice", "disruption", "agent_step", "agent_proposal", "memory_gap", "work_queue", "sales_entry", "revenue_entry", "day_closing", "reissue", "extra", "boarding", "coupon", "ticket", "payment", "pg_transaction",
            "stored_fare_item", "stored_fare", "sale_item", "sale", "news", "pnr_segment", "passenger", "pnr", "inventory", "flight");

    @Autowired protected FlightMapper flights;
    @Autowired protected Shelf shelf;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected TestClock clock;
    @Autowired private SettlementService settlements;
    protected LocalDate day;

    @BeforeEach
    protected void clean() {
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        clock.reset();
        shelf.refill();
        day = LocalDate.now(clock).plusDays(10);
    }

    /** 어떤 시험이 끝나도 좌석과 돈은 맞아야 한다. 그대로 시간이 흘러 모든 편이 떠나고 하루를 닫은 뒤에도 그래야 한다. */
    @AfterEach
    void balancesToTheEnd() {
        booksBalance();
        LocalDateTime last = jdbc.queryForObject("SELECT MAX(departure_at + NUMTODSINTERVAL(delay_minutes, 'MINUTE')) FROM flight", LocalDateTime.class);
        if (last == null || count("ticket") == 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate end = last.isAfter(now) ? last.toLocalDate() : now.toLocalDate();   // 오늘 환불한 돈까지 넘기도록 오늘도 닫는다
        clock.forward(Duration.between(now, end.plusDays(1).atTime(2, 10)));
        settlements.closeUntil(end);
        booksBalance();
        assertThat(jdbc.queryForList("""
                SELECT t.ticket_no FROM ticket t JOIN coupon c ON c.ticket_no = t.ticket_no JOIN flight f ON f.id = c.flight_id
                 WHERE f.cancelled_at IS NULL AND c.status IN ('CKIN', 'LFTD', 'FLWN') AND TRUNC(CAST(f.departure_at AS DATE)) <= (SELECT MAX(business_date) FROM day_closing)
                   AND NOT EXISTS (SELECT 1 FROM revenue_entry e WHERE e.pnr_id = t.pnr_id AND e.passenger_no = t.passenger_no AND e.segment_no = c.segment_no
                                      AND c.status = 'FLWN' AND e.kind = 'FLOWN')""")).as("닫은 날에 태운 손님은 모두 매출이 됐다").isEmpty();
    }

    protected void booksBalance() {
        assertThat(jdbc.queryForList("""
                SELECT i.flight_id, i.booking_class FROM inventory i
                 WHERE i.closed = 0 AND i.capacity <> i.available
                     + (SELECT NVL(SUM(s.seats), 0) FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id
                         WHERE s.flight_id = i.flight_id AND s.booking_class = i.booking_class AND (p.status IN ('HELD', 'TICKETING', 'TICKETED')
                            OR EXISTS (SELECT 1 FROM ticket t JOIN coupon c ON c.ticket_no = t.ticket_no WHERE t.pnr_id = p.id AND c.segment_no = s.segment_no AND c.status = 'FLWN')))
                     + (SELECT NVL(SUM(s.seats), 0) FROM reissue r JOIN pnr_segment s ON s.pnr_id = r.pnr_id AND s.segment_no = r.segment_no
                         WHERE r.flight_id = i.flight_id AND r.booking_class = i.booking_class AND r.status = 'PENDING')"""))
                .as("정원 = 남은 좌석 + 잡힌 좌석. 가는 편을 타고 오는 편만 환불했으면 탄 좌석은 그대로 잡혀 있다").isEmpty();
        assertThat(jdbc.queryForList("SELECT flight_id FROM inventory WHERE closed = 1 AND available > 0")).as("결항한 편에는 팔 좌석이 없다").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT p.locator FROM pnr p
                 WHERE (SELECT NVL(SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END), 0) FROM payment
                         WHERE pnr_id = p.id AND (status = 'DONE' OR (type = 'CANCEL' AND status <> 'FAILED')))
                    <> (SELECT NVL(SUM(amount), 0) FROM sales_entry WHERE pnr_id = p.id)""")).as("받은 돈 = 판 금액").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT p.locator FROM pnr p
                 WHERE (SELECT NVL(SUM(amount), 0) FROM sales_entry WHERE pnr_id = p.id)
                    <> (SELECT NVL(SUM(amount + airport), 0) FROM revenue_entry WHERE pnr_id = p.id)
                     + (SELECT NVL(SUM(CASE WHEN e.kind IS NULL OR (c.status = 'OPEN' AND i.refundable = 1) THEN i.amount END), 0)
                          FROM ticket t JOIN coupon c ON c.ticket_no = t.ticket_no AND c.status IN ('OPEN', 'CKIN', 'LFTD', 'FLWN')
                          JOIN stored_fare_item i ON i.stored_fare_id = t.stored_fare_id AND i.passenger_no = t.passenger_no AND i.segment_no = c.segment_no
                          LEFT JOIN revenue_entry e ON e.pnr_id = t.pnr_id AND e.passenger_no = t.passenger_no AND e.segment_no = c.segment_no
                         WHERE t.pnr_id = p.id)
                   AND NOT EXISTS (SELECT 1 FROM sales_entry s WHERE s.pnr_id = p.id AND s.kind = 'REFUND'
                                      AND NOT EXISTS (SELECT 1 FROM revenue_entry e WHERE e.pnr_id = p.id AND e.kind = 'KEPT'))"""))
                .as("판 금액 = 매출과 공항 몫 + 아직 쓰지 않은 구간. 환불한 예약은 그날을 닫은 다음에 본다").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT p.locator FROM pnr p
                 WHERE (SELECT NVL(SUM(amount), 0) FROM extra WHERE pnr_id = p.id AND status = 'ISSUED')
                    <> (SELECT NVL(SUM(i.amount), 0) FROM ticket t JOIN stored_fare_item i ON i.stored_fare_id = t.stored_fare_id AND i.passenger_no = t.passenger_no
                         WHERE t.pnr_id = p.id AND i.code IN ('XB', 'ST')
                           AND (t.status = 'ISSUED' OR p.status = 'CANCELLED' AND EXISTS (SELECT 1 FROM coupon c WHERE c.ticket_no = t.ticket_no AND c.segment_no = i.segment_no AND c.status = 'FLWN')))"""))
                .as("가지고 있는 부가서비스의 값 = 쓰는 항공권에 적힌 부가서비스 값. 남은 구간만 환불했으면 이미 탄 구간의 것만 남는다").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT b.flight_id, b.seat_no FROM boarding b
                  JOIN ticket t ON t.ticket_no = b.ticket_no
                  JOIN extra e ON e.flight_id = b.flight_id AND e.status = 'ISSUED'
                 WHERE (e.seat_no = b.seat_no AND (e.pnr_id <> t.pnr_id OR e.passenger_no <> t.passenger_no))
                    OR (e.pnr_id = t.pnr_id AND e.passenger_no = t.passenger_no AND e.seat_no <> b.seat_no)"""))
                .as("산 자리에는 산 손님만 앉고, 산 손님은 산 자리에 앉는다").isEmpty();
    }

    /** 여러 명이 한 순간에 같은 일을 한다. 업무 규칙으로 거절되면 그 코드를, 성공하면 "OK"를 돌려준다. */
    protected static List<String> together(int people, ThrowingTask task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < people; i++) {
                int no = i;
                Callable<String> one = () -> {
                    start.await();
                    try {
                        task.run(no);
                        return "OK";
                    } catch (BookingException e) {
                        return e.code();
                    }
                };
                results.add(pool.submit(one));
            }
            start.countDown();
            List<String> codes = new ArrayList<>();
            for (Future<String> r : results) {
                try {
                    codes.add(r.get(60, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    throw new AssertionError("뜻밖의 오류: " + e.getCause(), e.getCause());
                }
            }
            return codes;
        }
    }

    @FunctionalInterface
    protected interface ThrowingTask {
        void run(int no) throws Exception;
    }

    protected long flight(String no, LocalDateTime departure, String bookingClass, int seats) {
        return flight(no, "GMP", "CJU", departure, bookingClass, seats);
    }

    protected long flight(String no, String from, String to, LocalDateTime departure, String bookingClass, int seats) {
        return flight(no, from, to, departure, "OLD-94", bookingClass, seats);
    }

    protected long flight(String no, String from, String to, LocalDateTime departure, String cabin, String bookingClass, int seats) {
        flights.addFlight(no, from, to, departure, departure.plusMinutes(70), cabin);
        long id = flights.findId(no, departure);
        flights.addInventory(id, bookingClass, seats, FARE.getOrDefault(bookingClass, 50_000L));
        return id;
    }

    protected int available(long flight, String bookingClass) {
        return flights.available(flight, bookingClass);
    }

    protected int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    protected static void assertCode(String code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    protected static BookingRequest request(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        return new BookingRequest(segments, List.of(passengers), "010-0000-0000", null, false);
    }

    protected static BookingRequest.Segment seg(long flightId, String bookingClass) {
        return new BookingRequest.Segment(flightId, bookingClass);
    }

    protected static BookingRequest.Passenger adult() {
        return passenger(PassengerType.ADULT, null, null);
    }

    protected static BookingRequest.Passenger child() {
        return passenger(PassengerType.CHILD, LocalDate.now().minusYears(7), null);
    }

    protected static BookingRequest.Passenger infant(Integer adult) {
        return passenger(PassengerType.HELD_INFANT, LocalDate.now().minusMonths(8), adult);
    }

    protected static BookingRequest.Passenger passenger(PassengerType type, LocalDate birthDate, Integer adult) {
        return new BookingRequest.Passenger(type, "Hong", "Gildong", birthDate, adult);
    }

    /** 시험에서 시간을 앞으로 돌리는 시계. */
    public static class TestClock extends Clock {
        private volatile Duration ahead = Duration.ZERO;

        public void forward(Duration time) {
            ahead = ahead.plus(time);
        }

        void reset() {
            ahead = Duration.ZERO;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(ahead);
        }
    }

    @TestConfiguration
    static class Settings {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }
}
