package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static study.air.pnr.PassengerType.ADULT;
import static study.air.pnr.PassengerType.CHILD;
import static study.air.pnr.PassengerType.HELD_INFANT;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import study.air.common.BookingException;
import study.air.flight.Availability;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;
import study.air.pnr.BookingRequest;
import study.air.pnr.LocatorGenerator;
import study.air.pnr.PassengerType;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

@SpringBootTest
@ActiveProfiles("test")
class BookingTest {
    @Autowired PnrService pnrs;
    @Autowired FlightService search;
    @Autowired FlightMapper flights;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @MockitoSpyBean LocatorGenerator locators;

    LocalDate day;

    @BeforeEach
    void clean() {
        for (String table : List.of("pnr_segment", "passenger", "pnr", "inventory", "flight")) {
            jdbc.update("DELETE FROM " + table);
        }
        day = LocalDate.now(clock).plusDays(10);
    }

    @Test
    void 마지막_한_자리를_100명이_동시에_예약하면_한_명만_성공한다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "K", 1);

        Outcome outcome = together(100, i -> pnrs.book(request(List.of(seg(flight, "K")), adult())));

        assertThat(outcome.success).isEqualTo(1);
        assertThat(outcome.noSeats).isEqualTo(99);
        assertThat(flights.available(flight, "K")).isZero();
        assertThat(count("pnr")).isEqualTo(1);
    }

    @Test
    void 열_자리에_세_명씩_동시에_예약하면_세_건만_들어가고_한_자리가_남는다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "M", 10);

        Outcome outcome = together(30, i -> pnrs.book(request(List.of(seg(flight, "M")), adult(), adult(), child())));

        assertThat(outcome.success).isEqualTo(3);
        assertThat(flights.available(flight, "M")).isEqualTo(1);
    }

    @Test
    void 구간을_서로_다른_순서로_잡아도_멈추지_않는다() throws Exception {
        // 나중에 뜨는 편을 먼저 저장해 두면, 요청 순서와 번호 순서가 엇갈린다.
        long late = flight("ZX110", day.atTime(20, 0), "Y", 200);
        long early = flight("ZX101", day.atTime(7, 0), "Y", 200);
        long latest = flight("ZX120", day.plusDays(1).atTime(7, 0), "Y", 200);

        Outcome outcome = together(60, i -> pnrs.book(i % 2 == 0
                ? request(List.of(seg(early, "Y"), seg(late, "Y")), adult())
                : request(List.of(seg(early, "Y"), seg(late, "Y"), seg(latest, "Y")), adult())));

        assertThat(outcome.success).isEqualTo(60);
        assertThat(flights.available(early, "Y")).isEqualTo(140);
        assertThat(flights.available(late, "Y")).isEqualTo(140);
        assertThat(flights.available(latest, "Y")).isEqualTo(170);
    }

    @Test
    void 같은_예약을_동시에_여러_번_취소해도_좌석은_한_번만_돌아간다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        Pnr held = pnrs.book(request(List.of(seg(flight, "Y")), adult(), adult()));
        pnrs.book(request(List.of(seg(flight, "Y")), adult()));

        Outcome outcome = together(20, i -> pnrs.cancel(held.locator(), "HONG"));

        assertThat(outcome.success).isEqualTo(20);
        assertThat(flights.available(flight, "Y")).isEqualTo(4);
        assertThat(pnrs.retrieve(held.locator(), "HONG").status()).isEqualTo("CANCELLED");
    }

    @Test
    void 둘째_구간에_좌석이_없으면_첫째_구간도_잡지_않는다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long back = flight("ZX102", day.plusDays(2).atTime(9, 0), "Y", 0);

        assertCode("NO_SEATS", request(List.of(seg(go, "Y"), seg(back, "Y")), adult()));

        assertThat(flights.available(go, "Y")).isEqualTo(5);
        assertThat(count("pnr")).isZero();
    }

    @Test
    void 안고_타는_유아는_좌석을_줄이지_않고_어른과_짝을_이룬다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 2);

        Pnr pnr = pnrs.book(request(List.of(seg(flight, "Y")), infant(2), adult(), child()));

        assertThat(flights.available(flight, "Y")).isZero();
        assertThat(pnr.passengers()).extracting(Pnr.Passenger::type).containsExactly(HELD_INFANT, ADULT, CHILD);
        assertThat(pnr.passengers().getFirst().associatedAdultNo()).isEqualTo(2);
    }

    @Test
    void 승객_구성이_잘못되면_거절한다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        List<BookingRequest.Segment> s = List.of(seg(flight, "Y"));

        assertCode("ADULT_REQUIRED", request(s, child()));
        assertCode("INFANT_ADULT", request(s, adult(), infant(null)));
        assertCode("INFANT_ADULT", request(s, adult(), child(), infant(2)));
        assertCode("INFANT_ADULT", request(s, adult(), infant(1), infant(1)));
        assertCode("SEAT_COUNT", request(s, java.util.stream.Stream.generate(BookingTest::adult).limit(10).toArray(BookingRequest.Passenger[]::new)));
        assertThat(flights.available(flight, "Y")).isEqualTo(60);
    }

    @Test
    void 발권_시한은_하루_뒤와_출발_한_시간_전_가운데_이른_쪽이다() {
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        long far = flight("ZX101", now.plusDays(10), "Y", 5);
        long soon = flight("ZX102", now.plusHours(5), "Y", 5);
        long closed = flight("ZX103", now.plusMinutes(30), "Y", 5);

        assertThat(pnrs.book(request(List.of(seg(far, "Y")), adult())).ticketingLimit())
                .isBetween(now.plusHours(24).minusSeconds(1), now.plusHours(24).plusSeconds(30));
        assertThat(pnrs.book(request(List.of(seg(soon, "Y")), adult())).ticketingLimit()).isEqualTo(now.plusHours(4));
        assertCode("SALES_CLOSED", request(List.of(seg(closed, "Y")), adult()));
    }

    @Test
    void 앞_구간이_도착하기_전에_떠나는_편은_이을_수_없다() {
        long a = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long b = flight("ZX102", day.atTime(9, 30), "Y", 5);

        assertCode("SEGMENT_ORDER", request(List.of(seg(a, "Y"), seg(b, "Y")), adult()));
        assertCode("SEGMENT_ORDER", request(List.of(seg(a, "Y"), seg(a, "Y")), adult()));
    }

    @Test
    void 예약번호가_겹치면_다른_번호로_저장한다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        org.mockito.Mockito.doReturn("AAAAAA", "AAAAAA", "BBBBBB").when(locators).next();

        assertThat(pnrs.book(request(List.of(seg(flight, "Y")), adult())).locator()).isEqualTo("AAAAAA");
        assertThat(pnrs.book(request(List.of(seg(flight, "Y")), adult())).locator()).isEqualTo("BBBBBB");
        assertThat(flights.available(flight, "Y")).isEqualTo(3);
    }

    @Test
    void 성이_다르면_예약을_보여_주지도_취소하지도_않는다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        String locator = pnrs.book(request(List.of(seg(flight, "Y")), adult())).locator();

        assertThat(pnrs.retrieve(locator.toLowerCase(), "hong").locator()).isEqualTo(locator);
        assertThatThrownBy(() -> pnrs.retrieve(locator, "KIM")).isInstanceOf(BookingException.class);
        assertThatThrownBy(() -> pnrs.cancel(locator, "KIM")).isInstanceOf(BookingException.class);
        assertThat(flights.available(flight, "Y")).isEqualTo(4);
    }

    @Test
    void 검색은_그날_편만_남은_좌석이_충분한_등급만_아홉_자리까지_보여_준다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        flights.addInventory(flight, "K", 1);
        flight("ZX101", day.plusDays(1).atTime(0, 0), "Y", 60);

        List<Availability> found = search.search("gmp", "cju", day, 2);

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().classes()).containsExactly(new Availability.ClassSeats("Y", 9));
        assertThat(search.search("CJU", "GMP", day, 1)).isEmpty();
    }

    // ---- 도우미

    record Outcome(int success, int noSeats) {
    }

    interface Task {
        Object run(int i);
    }

    /** n개를 한꺼번에 출발시킨다. 좌석 부족 말고 다른 오류가 나면 시험이 실패한다. */
    static Outcome together(int n, Task task) throws Exception {
        AtomicInteger noSeats = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        int success = 0;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int no = i;
                Callable<Boolean> one = () -> {
                    start.await();
                    try {
                        task.run(no);
                        return true;
                    } catch (BookingException e) {
                        if (!e.code().equals("NO_SEATS")) {
                            throw e;
                        }
                        noSeats.incrementAndGet();
                        return false;
                    }
                };
                results.add(pool.submit(one));
            }
            start.countDown();
            for (Future<Boolean> r : results) {
                success += r.get(30, TimeUnit.SECONDS) ? 1 : 0;
            }
        }
        return new Outcome(success, noSeats.get());
    }

    long flight(String no, LocalDateTime departure, String bookingClass, int seats) {
        flights.addFlight(no, "GMP", "CJU", departure, departure.plusMinutes(70));
        long id = flights.findId(no, departure);
        flights.addInventory(id, bookingClass, seats);
        return id;
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    void assertCode(String code, BookingRequest request) {
        assertThatThrownBy(() -> pnrs.book(request))
                .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    static BookingRequest request(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        return new BookingRequest(segments, List.of(passengers), "010-0000-0000");
    }

    static BookingRequest.Segment seg(long flightId, String bookingClass) {
        return new BookingRequest.Segment(flightId, bookingClass);
    }

    static BookingRequest.Passenger adult() {
        return passenger(ADULT, null);
    }

    static BookingRequest.Passenger child() {
        return passenger(CHILD, null);
    }

    static BookingRequest.Passenger infant(Integer adult) {
        return passenger(HELD_INFANT, adult);
    }

    private static BookingRequest.Passenger passenger(PassengerType type, Integer adult) {
        return new BookingRequest.Passenger(type, "Hong", "Gildong", adult);
    }
}
