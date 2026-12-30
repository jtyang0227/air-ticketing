package study.air.desk;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.cabin.Cabin;
import study.air.cabin.Cabins;
import study.air.common.BookingException;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.flight.SeatClass;
import study.air.pnr.Waitlist;

/**
 * 비행기 한 대의 좌석을 등급마다 몇 석씩 얼마에 팔지 고친다. 싸게 팔 좌석을 줄이거나 늘리는 일이다(업계 말로 좌석 관리).
 * 이미 판 항공권의 값은 예약에 따로 적혀 있어서 바뀌지 않는다.
 */
@Service
class SeatControl {
    /** 등급 하나의 정원과 어른 운임. */
    record Plan(String bookingClass, int capacity, long amount) {
        static Plan of(FlightSheet.Line line) {
            return new Plan(line.bookingClass(), line.capacity(), line.amount());
        }
    }

    private final DeskMapper desk;
    private final FlightMapper flights;
    private final Cabins cabins;
    private final Waitlist waitlist;
    private final Clock clock;

    SeatControl(DeskMapper desk, FlightMapper flights, Cabins cabins, Waitlist waitlist, Clock clock) {
        this.desk = desk;
        this.flights = flights;
        this.cabins = cabins;
        this.waitlist = waitlist;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public FlightSheet sheet(long flightId) {
        return read(flightId);
    }

    /** before는 직원이 화면에서 본 값이다. 그사이 다른 직원이 고쳤으면 덮어쓰지 않고 멈춘다. 손님이 좌석을 산 것은 상관없다. */
    @Transactional
    public FlightSheet change(long flightId, List<Plan> before, List<Plan> after) {
        requireOpen(flightId);
        flights.lockSeats(flightId, null, 0);
        FlightSheet now = read(flightId);
        if (!now.classes().stream().map(Plan::of).collect(Collectors.toSet()).equals(Set.copyOf(before))) {
            throw BookingException.conflict("SHEET_CHANGED", "그사이 다른 직원이 이 편을 고쳤습니다. 지금 값을 다시 보고 고쳐 주세요.");
        }
        Map<String, Plan> wanted = after.stream().collect(Collectors.toMap(Plan::bookingClass, Function.identity(), (a, b) -> b));
        if (after.size() != wanted.size() || !wanted.keySet().equals(now.classes().stream().map(FlightSheet.Line::bookingClass).collect(Collectors.toSet()))) {
            throw BookingException.invalid("CLASSES", "이 편에 있는 등급마다 한 줄씩 적어야 합니다.");
        }
        int seats = after.stream().mapToInt(Plan::capacity).sum();
        if (seats > now.seats()) {
            throw BookingException.invalid("SEAT_TOTAL", "비행기 좌석은 " + now.seats() + "석인데 등급마다 나눈 좌석이 모두 " + seats + "석입니다.");
        }
        for (FlightSheet.Line line : now.classes()) {
            Plan plan = wanted.get(line.bookingClass());
            if (plan.capacity() < line.booked()) {
                throw BookingException.conflict("SEATS_SOLD", line.brand() + " 등급은 이미 " + line.booked() + "석이 나가서 그보다 줄일 수 없습니다.");
            }
            checkAmount(plan.amount());
        }
        now.classes().forEach(line -> desk.setClass(flightId, line.bookingClass(), wanted.get(line.bookingClass()).capacity(), wanted.get(line.bookingClass()).amount()));
        // 늘어난 좌석도 취소표와 똑같이, 다시 팔기 전에 기다리던 손님에게 먼저 준다.
        now.classes().stream().filter(line -> wanted.get(line.bookingClass()).capacity() > line.capacity())
                .forEach(line -> waitlist.offer(new SeatClass(flightId, line.bookingClass())));
        return read(flightId);
    }

    static void checkAmount(long amount) {
        if (amount < 1_000 || amount > 1_000_000 || amount % 100 != 0) {
            throw BookingException.invalid("AMOUNT", "운임은 1,000원부터 1,000,000원까지 100원 단위로 적어야 합니다.");
        }
    }

    public Flight requireOpen(long flightId) {
        Flight flight = found(flightId);
        if (flight.cancelled()) {
            throw BookingException.conflict("FLIGHT_CANCELLED", flight.flightNo() + "편은 결항됐습니다.");
        }
        if (!LocalDateTime.now(clock).isBefore(flight.leavesAt())) {
            throw BookingException.conflict("DEPARTED", "이미 떠난 편입니다.");
        }
        return flight;
    }

    private FlightSheet read(long flightId) {
        Flight flight = found(flightId);
        Cabin cabin = cabins.of(flight.cabin());
        return new FlightSheet(flight, cabin.aircraft(), cabin.capacity(), desk.classes(flightId));
    }

    private Flight found(long flightId) {
        Flight flight = flights.find(flightId);
        if (flight == null) {
            throw BookingException.notFound("FLIGHT_NOT_FOUND", "항공편을 찾을 수 없습니다.");
        }
        return flight;
    }
}
