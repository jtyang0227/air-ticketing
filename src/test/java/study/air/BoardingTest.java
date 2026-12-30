package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.boarding.CheckIn;
import study.air.boarding.CheckIn.Wish;
import study.air.boarding.Gate;
import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.disruption.Operations;
import study.air.disruption.Rebooking;
import study.air.fare.PassengerType;
import study.air.flight.SeatClass;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;
import study.air.ticket.TicketService;

/** 탑승 수속과 탑승. 따로 적지 않은 비행기는 94석이라 16줄이고, 비상구 옆은 8번 줄이다. */
class BoardingTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired TicketService tickets;
    @Autowired CheckIn checkIn;
    @Autowired Gate gate;
    @Autowired Disruptions disruptions;
    @Autowired Rebooking rebooking;

    private LocalDateTime departure;
    private long flight;
    private int keys;

    @BeforeEach
    void plane() {
        departure = LocalDateTime.now(clock).withNano(0).plusHours(20);
        flight = flight("ZX101", departure, "Y", 94);
    }

    /** 수속했거나 탄 손님에게만 자리가 있고, 그런 손님에게는 반드시 있다. */
    @AfterEach
    void seatsMatchCoupons() {
        assertThat(jdbc.queryForList("""
                SELECT c.ticket_no, c.status, b.seat_no
                  FROM coupon c
                  JOIN ticket t ON t.ticket_no = c.ticket_no
                  JOIN passenger p ON p.pnr_id = t.pnr_id AND p.passenger_no = t.passenger_no AND p.type <> 'HELD_INFANT'
                  LEFT JOIN boarding b ON b.ticket_no = c.ticket_no AND b.coupon_no = c.coupon_no
                 WHERE CASE WHEN c.status IN ('CKIN', 'LFTD', 'FLWN') THEN 1 ELSE 0 END <> NVL2(b.seat_no, 1, 0)
                    OR NVL2(b.boarded_at, 1, 0) <> CASE WHEN c.status IN ('LFTD', 'FLWN') THEN 1 ELSE 0 END"""))
                .as("수속한 손님과 자리가 맞는지").isEmpty();
    }

    // ---------- 수속 ----------

    @Test
    void 출발_24시간_전부터_30분_전까지_수속하고_늦어진_편은_닫는_시각도_늦어진다() {
        long tomorrow = flight("ZX103", LocalDateTime.now(clock).withNano(0).plusHours(25), "Y", 94);
        Pnr early = ticketed(tomorrow, adult());
        assertCode("CHECK_IN_NOT_OPEN", () -> anywhere(early, 1));
        clock.forward(Duration.ofMinutes(61));
        assertThat(seat(anywhere(early, 1), 1)).isEqualTo("1A");

        Pnr late = ticketed(tomorrow, adult());
        clock.forward(Duration.ofMinutes(23 * 60 + 40));
        assertCode("CHECK_IN_CLOSED", () -> anywhere(late, 1));
        assertCode("CHECK_IN_CLOSED", () -> checkIn.undo(early.locator(), "HONG", 1));
        disruptions.delay(tomorrow, 40, Reason.CONNECTION);
        assertThat(seat(anywhere(late, 1), 1)).isEqualTo("1B");
    }

    @Test
    void 일행은_가까이_앉히고_안고_타는_유아는_어른을_따라간다() {
        anywhere(ticketed(flight, adult()), 1);
        Pnr family = anywhere(ticketed(flight, adult(), adult(), child(), infant(1)), 1, 2, 3);

        assertThat(IntStream.rangeClosed(1, 3).mapToObj(no -> seat(family, no))).containsExactly("1D", "1E", "1F");
        assertThat(family.tickets()).extracting(t -> t.coupons().getFirst().status()).containsOnly("CKIN").hasSize(4);
        assertThat(checkIn.passes(family.locator(), "HONG", 1)).extracting(CheckIn.Pass::sequenceNo).containsExactly(2, 3, 4);
        assertCode("PASSENGER_NOT_FOUND", () -> anywhere(family, 4));
    }

    @Test
    void 같은_자리를_한꺼번에_골라도_한_명만_앉고_모두_수속하면_순번이_빠짐없이_나간다() throws Exception {
        List<Pnr> guests = IntStream.range(0, 40).mapToObj(i -> ticketed(flight, adult())).toList();

        List<String> same = together(40, i -> sit(guests.get(i), "12A"));
        assertThat(Collections.frequency(same, "OK")).isEqualTo(1);
        assertThat(Collections.frequency(same, "SEAT_TAKEN")).isEqualTo(39);

        assertThat(together(40, i -> anywhere(guests.get(i), 1))).containsOnly("OK");
        assertThat(jdbc.queryForList("SELECT sequence_no FROM boarding WHERE flight_id = ? ORDER BY 1", Integer.class, flight))
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 40).boxed().toList());
    }

    @Test
    void 한_명이라도_못_앉으면_일행_모두_수속되지_않는다() {
        sit(ticketed(flight, adult()), "3B");
        Pnr two = ticketed(flight, adult(), adult());

        assertCode("SEAT_TAKEN", () -> sit(two, "3A", "3B"));
        assertCode("SEAT_TAKEN", () -> sit(two, "3C", "3C"));
        assertCode("NO_SUCH_SEAT", () -> sit(two, "3C", "16E"));
        assertCode("PASSENGER_TWICE", () -> checkIn.checkIn(two.locator(), "HONG", 1, List.of(new Wish(1, "3C"), new Wish(1, "3D")), false));
        assertThat(count("boarding")).isEqualTo(1);
    }

    @Test
    void 일행끼리는_자리를_맞바꾸고_남과는_서로_기다리다_멈추지_않는다() throws Exception {
        Pnr couple = sit(ticketed(flight, adult(), adult()), "3A", "3B");
        Pnr swapped = sit(couple, "3B", "3A");
        assertThat(seat(swapped, 1) + seat(swapped, 2)).isEqualTo("3B3A");

        for (int round = 0; round < 10; round++) {
            Pnr left = sit(ticketed(flight, adult()), "5A");
            Pnr right = sit(ticketed(flight, adult()), "5B");
            assertThat(together(2, i -> sit(i == 0 ? left : right, i == 0 ? "5B" : "5A"))).containsOnly("SEAT_TAKEN");
            checkIn.undo(left.locator(), "HONG", 1);
            checkIn.undo(right.locator(), "HONG", 1);
        }
    }

    @Test
    void 비상구_옆에는_돕겠다고_한_15세_이상만_앉고_저절로_배정하지도_않는다() {
        Pnr family = ticketed(flight, adult(), adult(), child(), infant(1), passenger(PassengerType.ADULT, LocalDate.now().minusYears(14), null));
        for (int no : List.of(1, 3, 5)) {
            assertCode("EXIT_ROW", () -> checkIn.checkIn(family.locator(), "HONG", 1, List.of(new Wish(no, "8A")), true));
        }
        assertCode("EXIT_ROW_CONSENT", () -> checkIn.checkIn(family.locator(), "HONG", 1, List.of(new Wish(2, "8A")), false));
        assertThat(seat(checkIn.checkIn(family.locator(), "HONG", 1, List.of(new Wish(2, "8A")), true), 2)).isEqualTo("8A");

        long small = flight("ZX301", "PUS", "CJU", departure, "AT7-70", "Y", 70);   // 비상구 옆은 1번 줄 네 석이다
        fill(small, 66);
        assertThat(seats(small)).hasSize(66).doesNotContain("1A", "1C", "1D", "1F");
        assertCode("ONLY_EXIT_ROW", () -> anywhere(ticketed(small, adult()), 1));
    }

    @Test
    void 비행기마다_자리가_다르고_그_비행기에_없는_자리에는_앉지_못한다() {
        Map.of("738-189", List.of("1C", "1D"), "738-174", List.of("6A", "4A"), "32Q-194", List.of("10B", "10A"), "AT7-70", List.of("9C", "9B")).forEach((cabin, seat) -> {
            long plane = flight("ZX105", "GMP", "CJU", departure.plusMinutes(cabin.hashCode() % 60), cabin, "Y", 9);
            Pnr guest = ticketed(plane, adult());
            Pnr.Segment leg = guest.segments().getFirst();
            assertThat(checkIn.seats(guest.locator(), "HONG", 1).cabin()).satisfies(c -> {
                assertThat(c.code()).isEqualTo(cabin);
                assertThat(leg.aircraft()).isEqualTo(c.aircraft());
                assertThat(disruptions.on(leg.departureAt().toLocalDate()).flights()).filteredOn(f -> f.flightId() == plane).extracting(Operations.Row::aircraft).containsExactly(c.aircraft());
            });
            assertCode("NO_SUCH_SEAT", () -> sit(guest, seat.get(1)));
            assertThat(seat(sit(guest, seat.getFirst()), 1)).isEqualTo(seat.getFirst());
            assertThat(gate.view(plane).cabin().code()).isEqualTo(cabin);
        });
    }

    @Test
    void 두_자리씩_앉는_비행기에서도_일행은_통로를_덜_건너_앉는다() {
        long small = flight("ZX301", "PUS", "CJU", departure, "AT7-70", "Y", 70);
        anywhere(ticketed(small, adult()), 1);
        assertThat(seats(small)).containsExactly("2A");

        Pnr couple = anywhere(ticketed(small, adult(), adult()), 1, 2);
        assertThat(List.of(seat(couple, 1), seat(couple, 2))).as("2C와 2D는 통로를 사이에 둔다").containsExactly("2D", "2F");
        Pnr four = anywhere(ticketed(small, adult(), adult(), adult(), child()), 1, 2, 3, 4);
        assertThat(IntStream.rangeClosed(1, 4).mapToObj(no -> seat(four, no))).containsExactly("3A", "3C", "3D", "3F");
    }

    @Test
    void 넓은_자리는_산_손님의_것이라_고르지_못하고_다른_자리가_모자랄_때만_배정한다() {
        long wide = flight("ZX105", "GMP", "CJU", departure, "738-174", "Y", 174);
        Pnr guest = ticketed(wide, adult());
        assertCode("WIDE_SEAT", () -> sit(guest, "1A"));
        assertThat(seat(anywhere(guest, 1), 1)).isEqualTo("6A");
        fill(wide, 149);   // 174석에서 넓은 12석과 비상구 옆 12석을 빼면 150석이다
        assertThat(seats(wide)).hasSize(150).noneMatch(no -> no.matches("([123]|15|16)[A-F]"));

        Pnr couple = anywhere(ticketed(wide, adult(), adult()), 1, 2);
        assertThat(seat(couple, 1) + seat(couple, 2)).isEqualTo("1A1C");
        Pnr swapped = sit(couple, "1C", "1A");
        assertThat(seat(swapped, 1) + seat(swapped, 2)).as("배정받은 넓은 자리는 일행끼리 바꿔도 된다").isEqualTo("1C1A");
        assertCode("WIDE_SEAT", () -> sit(couple, "1C", "1D"));
    }

    @Test
    void 수속했으면_취소한_다음에_환불하고_그_자리는_다른_손님이_앉는다() {
        long other = flight("ZX105", departure.plusHours(3), "Y", 9);
        Pnr paid = sit(ticketed(flight, adult()), "7A");
        assertCode("COUPON_CHECKED_IN", () -> tickets.refundQuote(paid.locator(), "HONG"));
        assertCode("COUPON_CHECKED_IN", () -> tickets.reissueQuote(paid.locator(), "HONG", 1, new SeatClass(other, "Y")));

        Pnr undone = checkIn.undo(paid.locator(), "HONG", 1);
        assertThat(undone.tickets().getFirst().coupons().getFirst().seatNo()).isNull();
        checkIn.undo(paid.locator(), "HONG", 1);   // 두 번 눌러도 괜찮다
        tickets.refund(paid.locator(), "HONG", tickets.refundQuote(paid.locator(), "HONG").total());

        assertCode("NOT_TICKETED", () -> anywhere(paid, 1));
        assertThat(seat(sit(ticketed(flight, adult()), "7A"), 1)).isEqualTo("7A");
    }

    // ---------- 결항 ----------

    @Test
    void 결항하면_수속도_탑승도_없던_일이_되고_옮긴_편에서_다시_수속한다() {
        long next = flight("ZX105", departure.plusHours(3), "Y", 94);
        Pnr boarded = sit(ticketed(flight, adult(), infant(1)), "7A");
        scan(boarded);
        Pnr waiting = sit(ticketed(flight, adult()), "7B");

        disruptions.cancel(flight, Reason.WEATHER);
        assertCode("GATE_CLOSED", () -> scan(waiting));
        assertCode("FLIGHT_CANCELLED", () -> sit(waiting, "7C"));
        rebooking.run();

        assertThat(count("boarding")).isZero();
        assertThat(retrieve(boarded).tickets().stream().filter(t -> t.status().equals("ISSUED")).map(t -> t.coupons().getFirst()))
                .hasSize(2).allSatisfy(c -> assertThat(c.flightNo() + c.status()).isEqualTo("ZX105OPEN"));
        clock.forward(Duration.ofHours(1));
        assertThat(seat(sit(boarded, "7A"), 1)).isEqualTo("7A");
        assertThat(gate.view(next).seats()).hasSize(1);
    }

    @Test
    void 결항을_알리는_순간에_수속해도_뜨지_않는_편에_자리가_남지_않는다() throws Exception {
        for (int round = 0; round < 5; round++) {
            long lost = flight("ZX20" + round, departure.plusMinutes(round), "Y", 94);
            List<Pnr> guests = IntStream.range(0, 20).mapToObj(i -> ticketed(lost, adult())).toList();

            List<String> codes = together(21, i -> {
                if (i == 10) {
                    disruptions.cancel(lost, Reason.WEATHER);
                } else {
                    anywhere(guests.get(i < 10 ? i : i - 1), 1);
                }
            });

            assertThat(codes).containsAnyOf("OK").doesNotContain("SEAT_TAKEN");
            rebooking.run();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM boarding WHERE flight_id = ?", Integer.class, lost)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon WHERE status = 'CKIN'", Integer.class)).isZero();
        }
    }

    // ---------- 탑승구 ----------

    @Test
    void 같은_탑승권을_두_탑승구에서_동시에_찍어도_한_번만_탄다() throws Exception {
        for (int round = 0; round < 10; round++) {
            Pnr guest = anywhere(ticketed(flight, adult(), infant(1)), 1);
            assertThat(together(2, i -> scan(guest))).containsExactlyInAnyOrder("OK", "ALREADY_BOARDED");
            assertThat(retrieve(guest).tickets()).extracting(t -> t.coupons().getFirst().status()).containsOnly("LFTD");
        }
        assertThat(gate.view(flight).seats()).hasSize(10).allSatisfy(s -> assertThat(s.infants()).isEqualTo(1));
        assertThat(gate.view(flight).ticketed()).isEqualTo(10);
    }

    @Test
    void 다른_편이나_예전_탑승권으로는_타지_못한다() {
        long other = flight("ZX105", departure.plusHours(1), "Y", 94);
        Pnr guest = sit(ticketed(flight, adult()), "7A");
        String first = code(guest);

        assertCode("WRONG_FLIGHT", () -> gate.board(other, first));
        assertCode("BAD_PASS", () -> gate.board(flight, first.substring(0, 50)));
        sit(guest, "7B");
        assertCode("OLD_PASS", () -> gate.board(flight, first));
        String second = code(guest);
        checkIn.undo(guest.locator(), "HONG", 1);
        assertCode("OLD_PASS", () -> gate.board(flight, second));
        sit(guest, "9F");
        assertThat(gate.board(flight, code(guest)).seatNo()).isEqualTo("9F");
        assertCode("ALREADY_BOARDED", () -> sit(guest, "7A"));
        assertCode("ALREADY_BOARDED", () -> checkIn.undo(guest.locator(), "HONG", 1));
    }

    @Test
    void 떠난_뒤에는_탄_구간을_끝내고_수속만_한_손님은_규정대로_환불받는다() {
        Pnr boarded = sit(ticketed(flight, adult()), "7A");
        scan(boarded);
        Pnr missed = sit(ticketed(flight, adult()), "7B");
        clock.forward(Duration.ofHours(20));
        closeTwice();

        assertCode("GATE_CLOSED", () -> scan(boarded));
        assertThat(retrieve(boarded).tickets().getFirst().coupons().getFirst()).satisfies(c -> assertThat(c.status() + c.seatNo()).isEqualTo("FLWN7A"));
        assertCode("COUPON_USED", () -> tickets.refundQuote(boarded.locator(), "HONG"));
        assertThat(retrieve(missed).tickets().getFirst().coupons().getFirst().status()).isEqualTo("OPEN");
        assertThat(tickets.refundQuote(missed.locator(), "HONG").lines()).singleElement().satisfies(l -> assertThat(l.fee()).isEqualTo(15_000));
        tickets.refund(missed.locator(), "HONG", tickets.refundQuote(missed.locator(), "HONG").total());
        closeTwice();
        assertThat(retrieve(boarded).tickets().getFirst().coupons().getFirst().status()).isEqualTo("FLWN");
    }

    /** 서버마다 도는 일이라 같은 편을 두 번 마무리하게 될 수도 있다. */
    private void closeTwice() {
        gate.closeDeparted();
        gate.closeDeparted();
    }

    @Test
    void 늦어진_편은_새_시각이_지나야_마무리한다() {
        Pnr guest = anywhere(ticketed(flight, adult()), 1);
        disruptions.delay(flight, 90, Reason.AIRPORT);
        clock.forward(Duration.ofHours(20).plusMinutes(1));
        gate.closeDeparted();
        assertThat(scan(guest).seatNo()).isEqualTo("1A");
        clock.forward(Duration.ofMinutes(90));
        gate.closeDeparted();
        assertThat(retrieve(guest).tickets().getFirst().coupons().getFirst().status()).isEqualTo("FLWN");
    }

    @Test
    void 구간이_둘이면_탄_구간은_끝나고_다음_구간은_따로_수속한다() {
        long back = flight("ZX102", "CJU", "GMP", departure.plusHours(30), "Y", 94);
        Pnr trip = ticketed(List.of(seg(flight, "Y"), seg(back, "Y")), adult());
        assertCode("CHECK_IN_NOT_OPEN", () -> checkIn.checkIn(trip.locator(), "HONG", 2, List.of(new Wish(1, null)), false));
        scan(anywhere(trip, 1));
        clock.forward(Duration.ofHours(27));
        gate.closeDeparted();
        checkIn.checkIn(trip.locator(), "HONG", 2, List.of(new Wish(1, "2C")), false);
        assertThat(retrieve(trip).tickets().getFirst().coupons()).extracting(c -> c.status() + c.seatNo()).containsExactly("FLWN1A", "CKIN2C");
        assertCode("CHECK_IN_CLOSED", () -> checkIn.undo(trip.locator(), "HONG", 1));
    }

    /** 아홉 명씩 자리를 맡겨 이만큼 채운다. */
    private void fill(long flight, int people) {
        for (int left = people; left > 0; left -= 9) {
            int party = Math.min(left, 9);
            anywhere(ticketed(flight, IntStream.range(0, party).mapToObj(i -> adult()).toArray(BookingRequest.Passenger[]::new)), IntStream.rangeClosed(1, party).boxed().toArray(Integer[]::new));
        }
    }

    private List<String> seats(long flight) {
        return jdbc.queryForList("SELECT seat_no FROM boarding WHERE flight_id = ?", String.class, flight);
    }

    private Pnr ticketed(long flight, BookingRequest.Passenger... passengers) {
        return ticketed(List.of(seg(flight, "Y")), passengers);
    }

    private Pnr ticketed(List<BookingRequest.Segment> segments, BookingRequest.Passenger... passengers) {
        Pnr held = pnrs.book(request(segments, passengers));
        return tickets.pay(held.locator(), "HONG", held.total(), new TicketService.Card("test-0001", "key-1000000" + ++keys));
    }

    private Pnr retrieve(Pnr pnr) {
        return pnrs.retrieve(pnr.locator(), "HONG");
    }

    private Pnr anywhere(Pnr pnr, Integer... passengers) {
        return checkIn.checkIn(pnr.locator(), "HONG", 1, Arrays.stream(passengers).map(no -> new Wish(no, null)).toList(), false);
    }

    /** 1번 승객부터 차례로 이 자리에 앉는다. */
    private Pnr sit(Pnr pnr, String... seats) {
        return checkIn.checkIn(pnr.locator(), "HONG", 1, IntStream.range(0, seats.length).mapToObj(i -> new Wish(i + 1, seats[i])).toList(), false);
    }

    private static String seat(Pnr pnr, int passengerNo) {
        return pnr.tickets().stream().filter(t -> t.passengerNo() == passengerNo && t.status().equals("ISSUED")).findFirst().orElseThrow()
                .coupons().getFirst().seatNo();
    }

    private String code(Pnr pnr) {
        return checkIn.passes(pnr.locator(), "HONG", 1).getFirst().code();
    }

    private Gate.Seat scan(Pnr pnr) {
        return gate.board(flight, code(pnr));
    }
}
