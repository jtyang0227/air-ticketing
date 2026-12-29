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

/** 실제 Oracle과 Redis로 돌리는 시험의 공통 도구. 시험마다 표를 비우고 시작한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(AirTest.Settings.class)
public abstract class AirTest {
    /** 등급마다의 어른 운임. */
    private static final Map<String, Long> FARE = Map.of("Y", 89_000L, "M", 62_000L, "K", 19_900L);
    /** 자식 표부터 지워야 하므로 순서가 중요하다. */
    private static final List<String> TABLES = List.of("sms_message", "disruption_pnr", "notice", "disruption", "agent_step", "agent_proposal", "memory_gap", "lowest_fare", "work_queue", "sales_entry", "reissue", "boarding", "coupon", "ticket", "payment", "pg_transaction",
            "stored_fare_item", "stored_fare", "sale_item", "sale", "pnr_segment", "passenger", "pnr", "inventory", "flight");

    @Autowired protected FlightMapper flights;
    @Autowired protected Shelf shelf;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected TestClock clock;
    protected LocalDate day;

    @BeforeEach
    protected void clean() {
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        clock.reset();
        shelf.refill();
        day = LocalDate.now(clock).plusDays(10);
    }

    /** 어떤 시험이 끝나도 좌석과 돈은 맞아야 한다. */
    @AfterEach
    protected void booksBalance() {
        assertThat(jdbc.queryForList("""
                SELECT i.flight_id, i.booking_class FROM inventory i
                 WHERE i.closed = 0 AND i.capacity <> i.available
                     + (SELECT NVL(SUM(s.seats), 0) FROM pnr_segment s JOIN pnr p ON p.id = s.pnr_id
                         WHERE s.flight_id = i.flight_id AND s.booking_class = i.booking_class AND p.status IN ('HELD', 'TICKETING', 'TICKETED'))
                     + (SELECT NVL(SUM(s.seats), 0) FROM reissue r JOIN pnr_segment s ON s.pnr_id = r.pnr_id AND s.segment_no = r.segment_no
                         WHERE r.flight_id = i.flight_id AND r.booking_class = i.booking_class AND r.status = 'PENDING')"""))
                .as("정원 = 남은 좌석 + 잡힌 좌석").isEmpty();
        assertThat(jdbc.queryForList("SELECT flight_id FROM inventory WHERE closed = 1 AND available > 0")).as("결항한 편에는 팔 좌석이 없다").isEmpty();
        assertThat(jdbc.queryForList("""
                SELECT p.locator FROM pnr p
                 WHERE (SELECT NVL(SUM(CASE type WHEN 'APPROVE' THEN amount ELSE -amount END), 0) FROM payment
                         WHERE pnr_id = p.id AND (status = 'DONE' OR (type = 'CANCEL' AND status <> 'FAILED')))
                    <> (SELECT NVL(SUM(amount), 0) FROM sales_entry WHERE pnr_id = p.id)""")).as("받은 돈 = 판 금액").isEmpty();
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
        flights.addFlight(no, from, to, departure, departure.plusMinutes(70));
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
