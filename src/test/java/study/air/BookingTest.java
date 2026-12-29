package study.air;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static study.air.fare.PassengerType.ADULT;
import static study.air.fare.PassengerType.CHILD;
import static study.air.fare.PassengerType.HELD_INFANT;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import study.air.common.BookingException;
import study.air.flight.Availability;
import study.air.flight.FlightService;
import study.air.flight.LowestFares;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.LocatorGenerator;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

class BookingTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired FlightService search;
    @Autowired LowestFares lowest;
    @MockitoSpyBean LocatorGenerator locators;

    @Test
    void 마지막_한_자리를_100명이_동시에_예약하면_한_명만_성공한다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "K", 1);

        List<String> outcome = together(100, i -> pnrs.book(request(List.of(seg(flight, "K")), adult())));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(1);
        assertThat(outcome).filteredOn("NO_SEATS"::equals).hasSize(99);
        assertThat(flights.available(flight, "K")).isZero();
        assertThat(count("pnr")).isEqualTo(1);
    }

    @Test
    void 열_자리에_세_명씩_동시에_예약하면_세_건만_들어가고_한_자리가_남는다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "M", 10);

        List<String> outcome = together(30, i -> pnrs.book(request(List.of(seg(flight, "M")), adult(), adult(), child())));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(3);
        assertThat(flights.available(flight, "M")).isEqualTo(1);
    }

    @Test
    void 두_편을_함께_잡는_예약과_편을_바꾸는_예약이_엇갈려도_멈추지_않는다() throws Exception {
        // 나중에 뜨는 편을 먼저 저장해 두면 여정 순서와 번호 순서가 반대가 된다.
        long late = flight("ZX110", day.atTime(20, 0), "Y", 200);
        long early = flight("ZX101", day.atTime(7, 0), "Y", 200);
        List<Pnr> held = IntStream.range(0, 30).mapToObj(i -> pnrs.book(request(List.of(seg(late, "Y")), adult()))).toList();

        List<String> outcome = together(60, i -> {
            if (i % 2 == 0) {
                pnrs.book(request(List.of(seg(early, "Y"), seg(late, "Y")), adult()));
            } else {
                pnrs.changeSegment(held.get(i / 2).locator(), "HONG", 1, new SeatClass(early, "Y"));
            }
        });

        assertThat(outcome).filteredOn("OK"::equals).hasSize(60);
        assertThat(flights.available(early, "Y")).isEqualTo(140);
        assertThat(flights.available(late, "Y")).isEqualTo(170);
    }

    @Test
    void 같은_예약을_동시에_여러_번_취소해도_좌석은_한_번만_돌아간다() throws Exception {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        Pnr held = pnrs.book(request(List.of(seg(flight, "Y")), adult(), adult()));
        pnrs.book(request(List.of(seg(flight, "Y")), adult()));

        List<String> outcome = together(20, i -> pnrs.cancel(held.locator(), "HONG"));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(20);
        assertThat(flights.available(flight, "Y")).isEqualTo(4);
        assertThat(pnrs.retrieve(held.locator(), "HONG").status()).isEqualTo(Pnr.Status.CANCELLED);
    }

    @Test
    void 둘째_구간에_좌석이_없으면_첫째_구간도_잡지_않는다() {
        long go = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long back = flight("ZX102", day.plusDays(2).atTime(9, 0), "Y", 0);

        assertCode("NO_SEATS", () -> pnrs.book(request(List.of(seg(go, "Y"), seg(back, "Y")), adult())));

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

        assertCode("ADULT_REQUIRED", () -> pnrs.book(request(s, child())));
        assertCode("INFANT_ADULT", () -> pnrs.book(request(s, adult(), infant(null))));
        assertCode("INFANT_ADULT", () -> pnrs.book(request(s, adult(), child(), infant(2))));
        assertCode("INFANT_ADULT", () -> pnrs.book(request(s, adult(), infant(1), infant(1))));
        assertCode("SEAT_COUNT", () -> pnrs.book(request(s, java.util.stream.Stream.generate(BookingTest::adult).limit(10).toArray(BookingRequest.Passenger[]::new))));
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
        assertCode("SALES_CLOSED", () -> pnrs.book(request(List.of(seg(closed, "Y")), adult())));
    }

    @Test
    void 앞_구간이_도착하기_전에_떠나는_편은_이을_수_없다() {
        long a = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long b = flight("ZX102", day.atTime(9, 30), "Y", 5);

        assertCode("SEGMENT_ORDER", () -> pnrs.book(request(List.of(seg(a, "Y"), seg(b, "Y")), adult())));
        assertCode("SEGMENT_ORDER", () -> pnrs.book(request(List.of(seg(a, "Y"), seg(a, "Y")), adult())));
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
    void 검색은_그날_편의_값과_남은_좌석을_아홉_자리까지_보여_주고_모자라면_대기를_알려_준다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        flights.addInventory(flight, "K", 1, 19_900);
        flight("ZX101", day.plusDays(1).atTime(0, 0), "Y", 60);

        List<Availability> found = search.search("gmp", "cju", day, 2);

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().classes()).containsExactly(
                new Availability.ClassSeats("Y", "일반", 89_000, 101_700, 9, false),
                new Availability.ClassSeats("K", "특가", 19_900, 32_600, 1, true));
        assertThat(search.search("CJU", "GMP", day, 1)).isEmpty();
    }

    @Test
    void 어린이와_유아는_예약하는_날이_아니라_출발하는_날의_나이로_본다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 60);
        List<BookingRequest.Segment> s = List.of(seg(flight, "Y"));

        // 출발하는 날이 바로 두 번째 생일이면 유아가 아니고, 하루 뒤면 아직 유아다.
        assertCode("PASSENGER_AGE", () -> pnrs.book(request(s, adult(), passenger(HELD_INFANT, day.minusYears(2), 1))));
        pnrs.book(request(s, adult(), passenger(HELD_INFANT, day.minusYears(2).plusDays(1), 1)));
        assertCode("PASSENGER_AGE", () -> pnrs.book(request(s, adult(), passenger(CHILD, day.minusYears(12), null))));
        pnrs.book(request(s, adult(), passenger(CHILD, day.minusYears(12).plusDays(1), null)));
        assertCode("BIRTH_DATE", () -> pnrs.book(request(s, adult(), passenger(CHILD, null, null))));
    }

    @Test
    void 최저가_달력은_좌석이_남은_편만_날마다_등급마다_모은다() {
        long cheap = flight("ZX101", day.atTime(9, 0), "M", 1);
        long other = flight("ZX105", day.atTime(15, 0), "M", 5);
        jdbc.update("UPDATE inventory SET amount = 70000 WHERE flight_id = ?", other);
        flight("ZX101", day.plusDays(1).atTime(9, 0), "Y", 5);
        lowest.refresh();
        assertThat(lowest.between("gmp", "cju", day, day.plusDays(1))).containsExactly(
                new LowestFares.Day(day, "M", "할인", 74_700, 6), new LowestFares.Day(day.plusDays(1), "Y", "일반", 101_700, 5));

        pnrs.book(request(List.of(seg(cheap, "M")), adult()));
        clock.forward(Duration.ofMinutes(5));
        lowest.refresh();
        assertThat(lowest.between("GMP", "CJU", day, day)).containsExactly(new LowestFares.Day(day, "M", "할인", 82_700, 5));
    }
}
