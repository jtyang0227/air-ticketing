package study.air.pnr;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;

@Service
public class PnrService {
    /** 좌석을 잡은 뒤 발권해야 하는 시간(이 가상 항공사의 규칙). */
    static final Duration HOLD = Duration.ofHours(24);

    private final PnrMapper pnrs;
    private final FlightMapper flights;
    private final LocatorGenerator locators;
    private final Clock clock;

    public PnrService(PnrMapper pnrs, FlightMapper flights, LocatorGenerator locators, Clock clock) {
        this.pnrs = pnrs;
        this.flights = flights;
        this.locators = locators;
        this.clock = clock;
    }

    @Transactional
    public Pnr book(BookingRequest request) {
        LocalDateTime now = LocalDateTime.now(clock);
        int seats = checkPassengers(request.passengers());
        Flight first = checkItinerary(request.segments(), now);

        takeSeats(request.segments(), seats);

        LocalDateTime byHold = now.plus(HOLD);
        LocalDateTime byDeparture = first.departureAt().minus(FlightService.SALES_CLOSE);
        String locator = insertWithNewLocator(request.contactPhone(), byHold.isBefore(byDeparture) ? byHold : byDeparture, now);
        long id = pnrs.find(locator).id();
        // 유아는 어른을 가리키므로 어른을 먼저 저장한다.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < request.passengers().size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparing(i -> !request.passengers().get(i).type().seated()));
        order.forEach(i -> pnrs.insertPassenger(id, i + 1, request.passengers().get(i)));
        for (int i = 0; i < request.segments().size(); i++) {
            BookingRequest.Segment s = request.segments().get(i);
            pnrs.insertSegment(id, i + 1, s.flightId(), s.bookingClass(), seats);
        }
        return load(pnrs.find(locator));
    }

    /** 예약번호만으로는 열어 주지 않고, 승객 한 명의 성까지 맞아야 한다. */
    @Transactional(readOnly = true)
    public Pnr retrieve(String locator, String lastName) {
        return authorize(pnrs.find(locator.toUpperCase()), lastName);
    }

    /** 이미 취소한 예약을 다시 취소해도 좌석은 한 번만 돌아간다. */
    @Transactional
    public Pnr cancel(String locator, String lastName) {
        Pnr.Row row = pnrs.findForUpdate(locator.toUpperCase());
        Pnr pnr = authorize(row, lastName);
        if (pnr.status().equals("CANCELLED")) {
            return pnr;
        }
        pnrs.seatHolds(row.id()).forEach(h -> flights.returnSeats(h.flightId(), h.bookingClass(), h.seats()));
        pnrs.cancel(row.id(), LocalDateTime.now(clock));
        return load(pnrs.find(row.locator()));
    }

    private int checkPassengers(List<BookingRequest.Passenger> passengers) {
        int seats = (int) passengers.stream().filter(p -> p.type().seated()).count();
        if (seats > FlightService.MAX_SEATS) {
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
        return seats;
    }

    private Flight checkItinerary(List<BookingRequest.Segment> segments, LocalDateTime now) {
        Flight first = null;
        Flight previous = null;
        for (BookingRequest.Segment s : segments) {
            Flight flight = flights.find(s.flightId());
            if (flight == null) {
                throw BookingException.notFound("FLIGHT_NOT_FOUND", "항공편을 찾을 수 없습니다.");
            }
            if (flight.departureAt().minus(FlightService.SALES_CLOSE).isBefore(now)) {
                throw BookingException.conflict("SALES_CLOSED", flight.flightNo() + "편은 판매가 끝났습니다.");
            }
            if (previous != null && !flight.departureAt().isAfter(previous.arrivalAt())) {
                throw BookingException.invalid("SEGMENT_ORDER", "다음 구간은 앞 구간이 도착한 뒤에 출발해야 합니다.");
            }
            first = first == null ? flight : first;
            previous = flight;
        }
        return first;
    }

    /** 여러 구간을 늘 같은 순서로 잠가서, 두 예약이 서로를 기다리며 멈추는 일(교착)을 막는다. */
    private void takeSeats(List<BookingRequest.Segment> segments, int seats) {
        segments.stream()
                .sorted(Comparator.comparing(BookingRequest.Segment::flightId).thenComparing(BookingRequest.Segment::bookingClass))
                .forEach(s -> {
                    if (flights.takeSeats(s.flightId(), s.bookingClass(), seats) == 0) {
                        throw BookingException.conflict("NO_SEATS", s.bookingClass() + " 등급에 남은 좌석이 모자랍니다.");
                    }
                });
    }

    private String insertWithNewLocator(String phone, LocalDateTime limit, LocalDateTime now) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String locator = locators.next();
            try {
                pnrs.insert(locator, phone, limit, now);
                return locator;
            } catch (DuplicateKeyException e) {
                // Oracle은 실패한 문장만 되돌리므로 같은 트랜잭션에서 다른 번호로 다시 시도할 수 있다.
            }
        }
        throw new IllegalStateException("예약번호를 만들지 못했습니다.");
    }

    private Pnr authorize(Pnr.Row row, String lastName) {
        if (row != null) {
            Pnr pnr = load(row);
            if (pnr.passengers().stream().anyMatch(p -> p.lastName().equalsIgnoreCase(lastName.trim()))) {
                return pnr;
            }
        }
        throw BookingException.notFound("PNR_NOT_FOUND", "예약번호와 성이 맞는 예약이 없습니다.");
    }

    private Pnr load(Pnr.Row row) {
        return new Pnr(row.locator(), row.status(), row.contactPhone(), row.ticketingOption(), row.ticketingLimit(),
                pnrs.segments(row.id()), pnrs.passengers(row.id()));
    }
}
