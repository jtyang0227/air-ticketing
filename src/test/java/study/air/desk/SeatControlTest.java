package study.air.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.desk.SeatControl.Plan;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.flight.Availability;
import study.air.flight.FlightService;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

/** 94석인 비행기에서 열 석만 팔면서, 등급마다 몇 석을 얼마에 팔지 고친다. 정원 = 남은 좌석 + 잡힌 좌석인지는 AirTest가 시험마다 끝에 확인한다. */
class SeatControlTest extends AirTest {
    @Autowired SeatControl control;
    @Autowired PnrService pnrs;
    @Autowired FlightService search;
    @Autowired Disruptions disruptions;
    private long plane;

    @BeforeEach
    void tenSeats() {
        plane = flight("ZX101", day.atTime(9, 0), "Y", 6);
        flights.addInventory(plane, "M", 3, 62_000);
        flights.addInventory(plane, "K", 1, 29_700);
    }

    @Test
    void 싼_좌석을_늘리면_비싼_좌석이_그만큼_줄고_검색과_새_예약에_바로_쓰인다() {
        Pnr before = pnrs.book(request(List.of(seg(plane, "K")), adult()));
        pnrs.book(request(List.of(seg(plane, "Y")), adult(), adult()));

        FlightSheet sheet = control.change(plane, plan(6, 3, 1), List.of(new Plan("Y", 4, 95_000), new Plan("M", 2, 62_000), new Plan("K", 4, 19_900)));

        assertThat(sheet.seats()).isEqualTo(94);
        assertThat(sheet.classes()).extracting(FlightSheet.Line::bookingClass, FlightSheet.Line::capacity, FlightSheet.Line::booked, FlightSheet.Line::left, FlightSheet.Line::amount)
                .containsExactly(tuple("Y", 4, 2, 2, 95_000L), tuple("M", 2, 0, 2, 62_000L), tuple("K", 4, 1, 3, 19_900L));
        assertThat(search.search("GMP", "CJU", day, 1).getFirst().classes()).extracting(Availability.ClassSeats::fare, Availability.ClassSeats::bookableSeats)
                .contains(tuple(95_000L, 2), tuple(19_900L, 3));
        assertThat(pnrs.book(request(List.of(seg(plane, "K")), adult())).total()).isEqualTo(19_900 + 12_700);
        assertThat(pnrs.retrieve(before.locator(), "HONG").total()).as("이미 예약한 손님의 값은 그대로다").isEqualTo(29_700 + 12_700);
    }

    @Test
    void 나간_좌석보다_줄이거나_비행기에_없는_좌석을_만들_수_없다() {
        pnrs.book(request(List.of(seg(plane, "Y")), adult(), adult()));

        assertCode("SEATS_SOLD", () -> control.change(plane, plan(6, 3, 1), plan(1, 8, 1)));
        assertCode("SEAT_TOTAL", () -> control.change(plane, plan(6, 3, 1), plan(6, 3, 86)));
        assertCode("CLASSES", () -> control.change(plane, plan(6, 3, 1), plan(6, 3, 1).subList(0, 2)));
        assertCode("CLASSES", () -> control.change(plane, plan(6, 3, 1), List.of(new Plan("Y", 5, 89_000), new Plan("Y", 4, 89_000), new Plan("K", 1, 29_700))));
        for (long amount : new long[] {0, 900, 19_950, 1_000_100}) {
            assertCode("AMOUNT", () -> control.change(plane, plan(6, 3, 1), List.of(new Plan("Y", 6, amount), new Plan("M", 3, 62_000), new Plan("K", 1, 29_700))));
        }
        assertThat(control.sheet(plane).classes()).extracting(Plan::of).containsExactlyElementsOf(plan(6, 3, 1));
        assertThat(control.change(plane, plan(6, 3, 1), plan(6, 3, 85)).classes()).as("비행기 좌석만큼은 다 팔 수 있다").extracting(Plan::of).containsExactlyElementsOf(plan(6, 3, 85));
    }

    @Test
    void 두_직원이_같은_편을_고치면_늦은_쪽은_다시_보고_고친다() throws Exception {
        List<String> outcome = together(8, i -> control.change(plane, plan(6, 3, 1), plan(5 - i % 2, 3, 2 + i % 2)));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(1);
        assertThat(outcome).filteredOn(code -> !code.equals("OK")).containsOnly("SHEET_CHANGED");
    }

    @Test
    void 고치는_동안_손님이_몰려도_비행기보다_많이_팔리지_않는다() throws Exception {
        List<String> outcome = together(40, i -> {
            if (i == 20) {
                control.change(plane, plan(6, 3, 1), plan(3, 3, 4));
            } else {
                pnrs.book(request(List.of(seg(plane, i % 2 == 0 ? "Y" : "K")), adult()));
            }
        });

        FlightSheet sheet = control.sheet(plane);
        assertThat(sheet.classes().stream().mapToInt(FlightSheet.Line::capacity).sum()).isEqualTo(10);
        assertThat(sheet.classes()).allMatch(line -> line.booked() + line.left() == line.capacity());
        // 일반석이 넉 석 넘게 나간 뒤에 고치면 거절된다. 어느 쪽이든 손님이 산 좌석과 화면의 좌석은 맞아야 한다.
        assertThat(outcome.get(20)).isIn("OK", "SEATS_SOLD");
        assertThat(sheet.classes().stream().mapToInt(FlightSheet.Line::booked).sum()).isEqualTo((int) outcome.stream().filter("OK"::equals).count() - (outcome.get(20).equals("OK") ? 1 : 0));
    }

    @Test
    void 늘어난_좌석은_기다리던_손님이_먼저_받는다() {
        pnrs.book(request(List.of(seg(plane, "K")), adult()));
        Pnr waiting = pnrs.book(new BookingRequest(List.of(seg(plane, "K")), List.of(adult()), "010-0000-0000", null, true));
        assertThat(waiting.status()).isEqualTo(Pnr.Status.WAITLISTED);
        assertThat(control.sheet(plane).classes().getLast().waiting()).isEqualTo(1);

        FlightSheet sheet = control.change(plane, plan(6, 3, 1), plan(4, 3, 3));

        assertThat(pnrs.retrieve(waiting.locator(), "HONG").status()).isEqualTo(Pnr.Status.HELD);
        assertThat(sheet.classes().getLast()).satisfies(k -> {
            assertThat(k.left()).isEqualTo(1);
            assertThat(k.waiting()).isZero();
        });
    }

    @Test
    void 결항했거나_떠난_편은_고칠_수_없고_결항한_편에는_나간_좌석만_보인다() {
        pnrs.book(request(List.of(seg(plane, "Y")), adult(), adult()));
        disruptions.cancel(plane, Reason.WEATHER);
        assertCode("FLIGHT_CANCELLED", () -> control.change(plane, plan(6, 3, 1), plan(5, 3, 2)));
        assertThat(control.sheet(plane).classes().getFirst()).satisfies(y -> assertThat(List.of(y.capacity(), y.booked(), y.left())).containsExactly(6, 2, 0));

        long gone = flight("ZX103", LocalDateTime.now(clock).withNano(0).minusHours(1), "Y", 6);
        assertCode("DEPARTED", () -> control.change(gone, List.of(new Plan("Y", 6, 89_000)), List.of(new Plan("Y", 6, 90_000))));
        assertCode("FLIGHT_NOT_FOUND", () -> control.sheet(-1));
    }

    private static List<Plan> plan(int y, int m, int k) {
        return List.of(new Plan("Y", y, 89_000), new Plan("M", m, 62_000), new Plan("K", k, 29_700));
    }
}
