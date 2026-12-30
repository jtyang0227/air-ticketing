package study.air.pnr;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.fare.Fares;
import study.air.fare.PassengerType;
import study.air.fare.Quote;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;

@Service
public class PnrService {
    /** 이 인원부터는 단체로 보고, 시한이 지나도 바로 취소하지 않고 직원에게 먼저 알린다. */
    public static final int GROUP = 7;

    private final PnrMapper pnrs;
    private final FlightMapper flights;
    private final Seats seats;
    private final Fares fares;
    private final LocatorGenerator locators;
    private final Clock clock;

    public PnrService(PnrMapper pnrs, FlightMapper flights, Seats seats, Fares fares, LocatorGenerator locators, Clock clock) {
        this.pnrs = pnrs;
        this.flights = flights;
        this.seats = seats;
        this.fares = fares;
        this.locators = locators;
        this.clock = clock;
    }

    /** 같은 키로 부탁한 예약이 그사이 다른 곳에서 먼저 잡혔다. 이쪽에서 잡은 좌석은 트랜잭션과 함께 되돌아간다. */
    public static class AlreadyBooked extends RuntimeException {
    }

    /** 이 키로 이미 잡은 예약. 없으면 null. */
    @Transactional(readOnly = true)
    public Pnr booked(BookingRequest request, String key) {
        Pnr.Row row = key == null ? null : pnrs.findByKey(key);
        if (row != null && !row.contactPhone().equals(request.contactPhone())) {
            throw BookingException.invalid("KEY_REUSED", "다른 예약에 쓴 키입니다.");
        }
        return row == null ? null : view(row.id());
    }

    @Transactional
    public Pnr book(BookingRequest request) {
        return book(request, null);
    }

    @Transactional
    public Pnr book(BookingRequest request, String key) {
        LocalDateTime now = LocalDateTime.now(clock);
        int count = checkPassengers(request.passengers());
        List<Flight> itinerary = checkItinerary(request.seats(), now);
        checkAges(request.passengers(), itinerary);
        Quote quote = fares.quote(request.types(), request.seats());
        if (request.expectedTotal() != null) {
            checkTotal(request.expectedTotal(), quote.total());
        }

        boolean held = !request.waits();
        if (held) {
            seats.take(request.seats(), count);
        } else {
            requireFull(request.seats(), count);
        }
        LocalDateTime departure = itinerary.getFirst().departureAt();
        LocalDateTime limit = held
                ? Waitlist.earlier(now.plusMinutes(quote.ticketingMinutes()), departure.minus(FlightService.SALES_CLOSE))
                : departure.minus(Waitlist.CLOSE);
        boolean instant = quote.ticketingMinutes() < 60;
        String option = held && count >= GROUP && !instant ? "DELAY_TO_QUEUE" : "DELAY_TO_CANCEL";
        String locator = insertWithNewLocator(held ? Pnr.Status.HELD : Pnr.Status.WAITLISTED, request.contactPhone(), option, limit, key, now);
        long id = pnrs.find(locator).id();

        // 유아는 어른을 가리키므로 어른을 먼저 저장한다.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < request.passengers().size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> !request.passengers().get(i).type().seated()));
        order.forEach(i -> pnrs.insertPassenger(id, i + 1, request.passengers().get(i)));
        for (int i = 0; i < request.segments().size(); i++) {
            pnrs.insertSegment(id, i + 1, request.seats().get(i), count);
        }
        if (held) {
            fares.store(id, quote.items(), now);
        }
        return view(id);
    }

    /** 결제하기 전에 한 구간을 다른 편으로 바꾼다. 여정이 바뀌면 저장한 값은 버리고 다시 매긴다. */
    @Transactional
    public Pnr changeSegment(String locator, String lastName, int segmentNo, SeatClass to) {
        Pnr.Row row = lock(locator, lastName);
        requireHeld(row.status());
        LocalDateTime now = LocalDateTime.now(clock);
        Pnr.Segment old = replaceable(row.id(), segmentNo, to, now);
        seats.swap(old.seat(), to, old.seats());
        pnrs.changeSegment(row.id(), segmentNo, to);

        List<Pnr.Segment> segments = pnrs.segments(row.id());
        Quote quote = fares.quote(types(row.id()), segments.stream().map(Pnr.Segment::seat).toList());
        fares.store(row.id(), quote.items(), now);
        // 편을 바꿀 때마다 시한이 늘어나면 좌석을 끝없이 잡아 둘 수 있으므로, 시한은 줄기만 한다.
        LocalDateTime limit = Waitlist.earlier(now.plusMinutes(quote.ticketingMinutes()),
                segments.getFirst().departureAt().minus(FlightService.SALES_CLOSE));
        pnrs.setLimit(row.id(), Waitlist.earlier(row.ticketingLimit(), limit), row.ticketingOption());
        return view(row.id());
    }

    /** 예약번호만으로는 열어 주지 않고, 승객 한 명의 성까지 맞아야 한다. */
    @Transactional(readOnly = true)
    public Pnr retrieve(String locator, String lastName) {
        return view(authorize(pnrs.find(locator.toUpperCase()), lastName).id());
    }

    /** 예약 전체가 필요하지 않을 때 이름을 확인하고 구간만 읽는다. */
    @Transactional(readOnly = true)
    public List<Pnr.Segment> segments(String locator, String lastName) {
        return pnrs.segments(authorize(pnrs.find(locator.toUpperCase()), lastName).id());
    }

    /** 예약에 딸린 다른 기록을 읽기 전에 이름을 확인하고 예약의 번호만 준다. */
    @Transactional(readOnly = true)
    public long idOf(String locator, String lastName) {
        return authorize(pnrs.find(locator.toUpperCase()), lastName).id();
    }

    /** 이미 취소한 예약을 다시 취소해도 좌석은 한 번만 돌아간다. 발권한 예약은 항공권부터 정리해야 한다. */
    @Transactional
    public Pnr cancel(String locator, String lastName) {
        Pnr.Row row = lock(locator, lastName);
        switch (row.status()) {
            case HELD, WAITLISTED -> close(row, Pnr.Closing.REQUEST, pnrs.segments(row.id()));
            case TICKETING -> throw paying();
            case TICKETED -> throw BookingException.conflict("TICKETED_PNR", "이미 항공권이 나온 예약입니다. 무효나 환불로 정리해야 합니다.");
            case CANCELLED -> { }
        }
        return view(row.id());
    }

    // ---------- 아래는 다른 작업이 트랜잭션 안에서 함께 쓰는 부분이다 ----------

    /** 같은 예약을 두 곳에서 동시에 바꾸지 못하게 잠그고, 승객 이름까지 확인한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Pnr.Row lock(String locator, String lastName) {
        return authorize(pnrs.findForUpdate(locator.toUpperCase()), lastName);
    }

    /** 예약을 닫고, 아직 타지 않은 구간의 좌석을 돌려준다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void close(Pnr.Row row, Pnr.Closing reason, List<Pnr.Segment> unused) {
        pnrs.close(row.id(), reason, LocalDateTime.now(clock));
        if (row.status() != Pnr.Status.WAITLISTED) {
            seats.giveBack(unused.stream().map(Pnr.Segment::seat).toList(), unused.getFirst().seats());
        }
    }

    public static void requireHeld(Pnr.Status status) {
        switch (status) {
            case HELD -> { }
            case WAITLISTED -> throw BookingException.conflict("WAITLISTED_PNR", "아직 좌석이 확정되지 않은 대기 예약입니다.");
            case TICKETING -> throw paying();
            case TICKETED -> throw BookingException.conflict("ALREADY_TICKETED", "이미 항공권이 나온 예약입니다.");
            case CANCELLED -> throw BookingException.conflict("PNR_CANCELLED", "취소된 예약입니다.");
        }
    }

    /** 결항한 편이 든 예약은 결제를 받지 않는다. */
    public static void requireFlying(List<Pnr.Segment> segments) {
        segments.stream().filter(Pnr.Segment::cancelled).findFirst().ifPresent(s -> {
            throw cancelledFlight(s.flightNo());
        });
    }

    private static BookingException cancelledFlight(String flightNo) {
        return BookingException.conflict("FLIGHT_CANCELLED", flightNo + "편은 결항됐습니다.");
    }

    public static BookingException paying() {
        return BookingException.conflict("PAYMENT_IN_PROGRESS", "결제 결과를 확인하는 중입니다. 잠시 뒤에 다시 열어 보세요.");
    }

    public static void checkTotal(long seen, long now) {
        if (seen != now) {
            throw BookingException.conflict("PRICE_CHANGED", "보신 금액은 %,d원인데 지금은 %,d원입니다.".formatted(seen, now));
        }
    }

    /** 바꾸려는 구간을 확인하고 지금 구간을 돌려준다. 특가로는 바꿀 수 없다. 그러지 않으면 특가 대기열을 건너뛰게 된다. */
    public Pnr.Segment replaceable(long pnrId, int segmentNo, SeatClass to, LocalDateTime now) {
        List<Pnr.Segment> segments = pnrs.segments(pnrId);
        if (segmentNo < 1 || segmentNo > segments.size()) {
            throw BookingException.invalid("SEGMENT_NOT_FOUND", "그 구간은 이 예약에 없습니다.");
        }
        Pnr.Segment old = segments.get(segmentNo - 1);
        if (old.seat().equals(to)) {
            throw BookingException.invalid("SAME_SEGMENT", "지금과 같은 편, 같은 등급입니다.");
        }
        if (fares.quote(List.of(PassengerType.ADULT), List.of(to)).ticketingMinutes() < 60) {
            throw BookingException.conflict("SALE_FARE", "특가로는 바꿀 수 없습니다.");
        }
        Flight next = flights.find(to.flightId());
        if (!next.origin().equals(old.origin()) || !next.destination().equals(old.destination())) {
            throw BookingException.invalid("ROUTE", "출발지와 도착지가 같은 편으로만 바꿀 수 있습니다.");
        }
        List<SeatClass> itinerary = new ArrayList<>(segments.stream().map(Pnr.Segment::seat).toList());
        itinerary.set(segmentNo - 1, to);
        checkOrder(itinerary);
        checkOpen(next, now);
        return old;
    }

    /** 그 편이 이 구간의 앞뒤 며칠 안에 떠나는지. */
    public boolean near(Pnr.Segment segment, SeatClass to, int days) {
        LocalDate there = flights.find(to.flightId()).departureAt().toLocalDate();
        return Math.abs(ChronoUnit.DAYS.between(segment.departureAt().toLocalDate(), there)) <= days;
    }

    public List<PassengerType> types(long pnrId) {
        return pnrs.passengers(pnrId).stream().map(Pnr.Passenger::type).toList();
    }

    public Pnr view(long id) {
        Pnr.Row row = pnrs.get(id);
        Fares.Stored stored = fares.stored(id);
        Map<String, List<Pnr.Coupon>> coupons = pnrs.coupons(id).stream().collect(Collectors.groupingBy(PnrMapper.CouponRow::ticketNo,
                Collectors.mapping(PnrMapper.CouponRow::coupon, Collectors.toList())));
        List<Pnr.Ticket> tickets = pnrs.tickets(id).stream().map(t -> new Pnr.Ticket(t.ticketNo(), t.passengerNo(), t.status(),
                t.originalNo(), t.issuedAt(), coupons.getOrDefault(t.ticketNo(), List.of()))).toList();
        List<Pnr.Segment> segments = pnrs.segments(id);
        boolean troubled = row.cancelReason() == Pnr.Closing.DISRUPTION || segments.stream().anyMatch(s -> s.waived() || s.delayMinutes() > 0);
        return new Pnr(row.locator(), row.status(), row.cancelReason(), row.contactPhone(), row.ticketingOption(), row.ticketingLimit(),
                stored == null ? null : stored.total(), pnrs.refunded(id), segments, pnrs.passengers(id),
                stored == null ? List.of() : stored.items(), tickets, tickets.isEmpty() ? List.of() : pnrs.extras(id), troubled ? pnrs.troubles(id) : List.of());
    }

    // ---------- 확인 ----------

    private int checkPassengers(List<BookingRequest.Passenger> passengers) {
        int count = (int) passengers.stream().filter(p -> p.type().seated()).count();
        if (count > FlightService.MAX_SEATS) {
            throw BookingException.invalid("SEAT_COUNT", "한 예약에는 좌석을 9석까지 담을 수 있습니다.");
        }
        if (passengers.stream().noneMatch(p -> p.type() == PassengerType.ADULT)) {
            throw BookingException.invalid("ADULT_REQUIRED", "어른이 한 명 이상 있어야 합니다.");
        }
        Set<Integer> holding = new HashSet<>();
        for (BookingRequest.Passenger p : passengers) {
            Integer adult = p.associatedAdult();
            if (p.type() != PassengerType.HELD_INFANT) {
                if (adult != null) {
                    throw BookingException.invalid("INFANT_ADULT", "유아가 아닌 승객에게는 안는 어른을 적지 않습니다.");
                }
                continue;
            }
            boolean isAdult = adult != null && adult >= 1 && adult <= passengers.size()
                    && passengers.get(adult - 1).type() == PassengerType.ADULT;
            if (!isAdult || !holding.add(adult)) {
                throw BookingException.invalid("INFANT_ADULT", "유아마다 안고 탈 어른이 한 명씩 있어야 합니다.");
            }
        }
        return count;
    }

    /** 손님이 고른 유형을 그대로 믿지 않고 생일로 확인한다. 어른은 생일을 적었을 때만 본다. */
    private static void checkAges(List<BookingRequest.Passenger> passengers, List<Flight> itinerary) {
        for (BookingRequest.Passenger p : passengers) {
            if (p.birthDate() == null) {
                if (p.type() != PassengerType.ADULT) {
                    throw BookingException.invalid("BIRTH_DATE", "어린이와 유아는 생일을 적어야 합니다.");
                }
            } else if (!itinerary.stream().allMatch(f -> p.type().fits(p.birthDate(), f.departureAt().toLocalDate()))) {
                throw BookingException.invalid("PASSENGER_AGE", p.firstName() + " 승객은 출발하는 날 나이가 고른 유형과 맞지 않습니다.");
            }
        }
    }

    /** 좌석이 있으면 대기로 받지 않는다. 그러지 않으면 대기로 신청해서 특가 대기열을 건너뛸 수 있다. */
    private void requireFull(List<SeatClass> segments, int count) {
        if (segments.size() > 1) {
            throw BookingException.invalid("WAITLIST_SEGMENT", "대기는 한 구간씩 받습니다.");
        }
        SeatClass seat = segments.getFirst();
        if (flights.available(seat.flightId(), seat.bookingClass()) >= count) {
            throw BookingException.conflict("SEATS_AVAILABLE", "지금 좌석이 있습니다. 대기하지 않고 바로 예약할 수 있습니다.");
        }
    }

    private List<Flight> checkItinerary(List<SeatClass> segments, LocalDateTime now) {
        List<Flight> itinerary = checkOrder(segments);
        itinerary.forEach(flight -> checkOpen(flight, now));
        return itinerary;
    }

    /** 결항한 구간은 어차피 바꿔야 하므로 앞뒤를 견줄 때 뺀다. */
    private List<Flight> checkOrder(List<SeatClass> segments) {
        List<Flight> itinerary = new ArrayList<>();
        Flight before = null;
        for (SeatClass s : segments) {
            Flight flight = flights.find(s.flightId());
            if (flight == null) {
                throw BookingException.notFound("FLIGHT_NOT_FOUND", "항공편을 찾을 수 없습니다.");
            }
            if (!flight.cancelled()) {
                if (before != null && !flight.leavesAt().isAfter(before.landsAt())) {
                    throw BookingException.invalid("SEGMENT_ORDER", "다음 구간은 앞 구간이 도착한 뒤에 출발해야 합니다.");
                }
                before = flight;
            }
            itinerary.add(flight);
        }
        return itinerary;
    }

    private static void checkOpen(Flight flight, LocalDateTime now) {
        if (flight.cancelled()) {
            throw cancelledFlight(flight.flightNo());
        }
        if (flight.departureAt().minus(FlightService.SALES_CLOSE).isBefore(now)) {
            throw BookingException.conflict("SALES_CLOSED", flight.flightNo() + "편은 판매가 끝났습니다.");
        }
    }

    // ---------- 저장 ----------

    private String insertWithNewLocator(Pnr.Status status, String phone, String option, LocalDateTime limit, String key, LocalDateTime now) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String locator = locators.next();
            try {
                pnrs.insert(locator, status, phone, option, limit, key, now);
                return locator;
            } catch (DuplicateKeyException e) {
                if (key != null && pnrs.findByKey(key) != null) {
                    throw new AlreadyBooked();
                }
                // Oracle은 실패한 문장만 되돌리므로 같은 트랜잭션에서 다른 번호로 다시 시도할 수 있다.
            }
        }
        throw new IllegalStateException("예약번호를 만들지 못했습니다.");
    }

    private Pnr.Row authorize(Pnr.Row row, String lastName) {
        if (row != null && pnrs.passengers(row.id()).stream().anyMatch(p -> p.lastName().equalsIgnoreCase(lastName.trim()))) {
            return row;
        }
        throw BookingException.notFound("PNR_NOT_FOUND", "예약번호와 성이 맞는 예약이 없습니다.");
    }
}
