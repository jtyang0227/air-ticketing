package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import study.air.common.BookingException;
import study.air.flight.FlightMapper;
import study.air.pnr.BookingRequest;
import study.air.pnr.PassengerType;

/** 실제 Oracle과 Redis로 돌리는 시험의 공통 도구. 시험마다 표를 비우고 시작한다. */
@SpringBootTest
@ActiveProfiles("test")
public abstract class AirTest {
    /** 자식 표부터 지워야 하므로 순서가 중요하다. */
    private static final List<String> TABLES = List.of("sale_item", "sale", "pnr_segment", "passenger", "pnr", "inventory", "flight");

    @Autowired protected FlightMapper flights;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected Clock clock;
    protected LocalDate day;

    @BeforeEach
    void clean() {
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        day = LocalDate.now(clock).plusDays(10);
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
        flights.addFlight(no, "GMP", "CJU", departure, departure.plusMinutes(70));
        long id = flights.findId(no, departure);
        flights.addInventory(id, bookingClass, seats);
        return id;
    }

    protected int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    protected static void assertCode(String code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    protected static BookingRequest request(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        return new BookingRequest(segments, List.of(passengers), "010-0000-0000");
    }

    protected static BookingRequest.Segment seg(long flightId, String bookingClass) {
        return new BookingRequest.Segment(flightId, bookingClass);
    }

    protected static BookingRequest.Passenger adult() {
        return passenger(PassengerType.ADULT, null);
    }

    protected static BookingRequest.Passenger child() {
        return passenger(PassengerType.CHILD, null);
    }

    protected static BookingRequest.Passenger infant(Integer adult) {
        return passenger(PassengerType.HELD_INFANT, adult);
    }

    private static BookingRequest.Passenger passenger(PassengerType type, Integer adult) {
        return new BookingRequest.Passenger(type, "Hong", "Gildong", adult);
    }
}
