package study.air.practice;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import study.air.boarding.CheckIn;
import study.air.boarding.Gate;
import study.air.cabin.Cabin;
import study.air.common.BookingException;
import study.air.fare.PassengerType;
import study.air.flight.FlightMapper;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;
import study.air.sale.Place;
import study.air.sale.SaleBoard;
import study.air.sale.SaleService;
import study.air.ticket.TicketService;

/** 화면을 보여 주거나 속도를 잴 때 쓰는 연습용 기능. 내 컴퓨터에서만 켠다. */
@RestController
@RequestMapping("/api/practice")
@ConditionalOnBooleanProperty("air.practice")
class PracticeController {
    private static final BookingRequest.Passenger GUEST = new BookingRequest.Passenger(PassengerType.ADULT, "GUEST", "PRACTICE", null, null);

    record NewSale(@Min(1) @Max(8) int flights, @Min(1) @Max(194) int seats, @Min(0) @Max(3600) int opensInSeconds,
                   @Min(1) @Max(1440) int minutes, @Min(1) @Max(1000) int admitLimit) {
    }

    record Crowd(@Min(1) @Max(3000) int people, @Min(1) @Max(60) int overSeconds) {
    }

    record Guests(@Min(1) @Max(200) int seats) {
    }

    private final FlightMapper flights;
    private final SaleService sales;
    private final TicketService tickets;
    private final CheckIn checkIn;
    private final Gate gate;
    private final PracticeMapper practice;
    private final Clock clock;

    PracticeController(FlightMapper flights, SaleService sales, TicketService tickets, CheckIn checkIn, Gate gate, PracticeMapper practice, Clock clock) {
        this.flights = flights;
        this.sales = sales;
        this.tickets = tickets;
        this.checkIn = checkIn;
        this.gate = gate;
        this.practice = practice;
        this.clock = clock;
    }

    /** 가짜 손님들이 한 명에서 네 명씩 이 편의 항공권을 산다. 결항을 연습하려면 타고 갈 손님이 있어야 한다. 팔린 좌석 수를 돌려준다. */
    @PostMapping("/flights/{id}/guests")
    int guests(@PathVariable long id, @Valid @RequestBody Guests request) {
        AtomicInteger sold = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(10, Thread.ofVirtual().factory())) {
            for (int left = request.seats(); left > 0; ) {
                int party = Math.min(left, ThreadLocalRandom.current().nextInt(1, 5));
                left -= party;
                pool.submit(() -> buy(id, party) ? sold.addAndGet(party) : 0);
            }
        }
        return sold.get();
    }

    private boolean buy(long flightId, int party) {
        List<String> classes = new ArrayList<>(List.of("Y", "Y", "M", "K"));
        Collections.shuffle(classes, ThreadLocalRandom.current());
        for (String bookingClass : classes) {
            try {
                Pnr held = sales.book(new BookingRequest(List.of(new BookingRequest.Segment(flightId, bookingClass)), Collections.nCopies(party, GUEST), "010-0000-0000", null, null), null);
                tickets.pay(held.locator(), GUEST.lastName(), held.total(), new TicketService.Card("practice-card-0001", "guest-" + UUID.randomUUID()));
                return true;
            } catch (BookingException e) {
                // 그 등급에는 자리가 없거나 줄을 서야 한다. 다른 등급을 본다.
            }
        }
        return false;
    }

    /** 이 편의 가짜 손님들이 10초에 걸쳐 탑승 수속을 한다. 끝내 수속하지 않는 손님도 있다. */
    @PostMapping("/flights/{id}/check-in")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void checkIn(@PathVariable long id) {
        come(id, 10, this::sit);
    }

    /** 수속한 가짜 손님들이 20초에 걸쳐 탑승구에 와서 탑승권을 찍는다. */
    @PostMapping("/flights/{id}/board")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void board(@PathVariable long id) {
        come(id, 20, guest -> checkIn.passes(guest.locator(), GUEST.lastName(), guest.segmentNo()).forEach(pass -> gate.board(id, pass.code())));
    }

    private void come(long flightId, int overSeconds, Consumer<PracticeMapper.Guest> work) {
        List<PracticeMapper.Guest> guests = practice.guests(flightId, GUEST.lastName());
        if (guests.isEmpty()) {
            throw BookingException.conflict("NO_GUESTS", "이 편에 연습용 손님이 없습니다. 직원 화면의 운항에서 그날을 고르고 먼저 태워 주세요.");
        }
        for (PracticeMapper.Guest guest : guests) {
            if (ThreadLocalRandom.current().nextInt(12) == 0) {
                continue;
            }
            long arrives = ThreadLocalRandom.current().nextLong(overSeconds * 1000L);
            Thread.startVirtualThread(() -> {
                try {
                    Thread.sleep(arrives);
                    work.accept(guest);
                } catch (BookingException e) {
                    // 이미 했거나 수속하는 시간이 아니다.
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    /** 좌석표를 보고 고르는 사이에 다른 손님이 그 자리에 앉으면 다시 본다. */
    private void sit(PracticeMapper.Guest guest) {
        for (int tries = 0; tries < 5; tries++) {
            CheckIn.SeatMap seats = checkIn.seats(guest.locator(), GUEST.lastName(), guest.segmentNo());
            try {
                checkIn.checkIn(guest.locator(), GUEST.lastName(), guest.segmentNo(), pick(seats, guest.people()), false);
                return;
            } catch (BookingException e) {
                if (!e.code().equals("SEAT_TAKEN")) {
                    throw e;
                }
            }
        }
    }

    /** 일행이 한 줄에 앉을 수 있는 줄을 아무 데나 골라 창가부터 앉는다. 비상구 옆과 넓은 자리는 비켜 가고, 그런 줄이 없으면 자리를 맡긴다. */
    private static List<CheckIn.Wish> pick(CheckIn.SeatMap seats, int people) {
        List<List<String>> rows = new ArrayList<>(seats.cabin().seats().stream()
                .filter(s -> s.kind() != Cabin.Kind.EXIT && s.kind() != Cabin.Kind.WIDE && !seats.taken().contains(s.no()))
                .collect(Collectors.groupingBy(s -> s.no().substring(0, s.no().length() - 1), Collectors.mapping(Cabin.Seat::no, Collectors.toList()))).values());
        Collections.shuffle(rows, ThreadLocalRandom.current());
        List<String> row = rows.stream().filter(free -> free.size() >= people).findFirst().orElse(Collections.nCopies(people, null));
        List<String> together = ThreadLocalRandom.current().nextBoolean() ? row : row.reversed();
        return IntStream.range(0, people).mapToObj(i -> new CheckIn.Wish(i + 1, together.get(i))).toList();
    }

    /** 특가 전용 임시편을 만들고, 몇 초 뒤에 열리는 특가를 하나 연다. */
    @PostMapping("/sales")
    SaleBoard openSale(@Valid @RequestBody NewSale request) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; ids.size() < request.flights(); i++) {
            LocalDate day = LocalDate.now(clock).plusDays(14 + i / 960);
            LocalDateTime departure = day.atTime(6, 0).plusMinutes(i % 960);
            String no = "ZX" + (9001 + i % 960);   // 같은 날 같은 번호로 두 번 뜨는 편은 없다
            if (flights.addFlight(no, "GMP", "CJU", departure, departure.plusMinutes(70), "32Q-194") == 1) {
                long id = flights.findId(no, departure);
                flights.addInventory(id, "K", request.seats(), 19_900);
                ids.add(id);
            }
        }
        LocalDateTime opensAt = now.plusSeconds(request.opensInSeconds());
        long sale = sales.create("연습 특가", opensAt, opensAt.plusMinutes(request.minutes()), request.admitLimit(), SaleService.SEAT_CLASS, ids);
        sales.forgetSeats();
        return sales.board(sale);
    }

    /** 가짜 손님들이 특가가 열린 뒤 몇 초에 걸쳐 줄을 서고, 차례가 되면 잠깐 고민하다가 한 자리씩 예약한다. */
    @PostMapping("/sales/{id}/crowd")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void crowd(@PathVariable long id, @Valid @RequestBody Crowd request) {
        long opensIn = Math.max(0, Duration.between(LocalDateTime.now(clock), sales.board(id).sale().opensAt()).toMillis());
        for (int i = 0; i < request.people(); i++) {
            long arrives = opensIn + ThreadLocalRandom.current().nextLong(request.overSeconds() * 1000L);
            Thread.startVirtualThread(() -> visit(id, arrives));
        }
    }

    private void visit(long id, long arrives) {
        try {
            Thread.sleep(arrives);
            Place place = sales.enter(id);
            while (place.status() == Place.Status.WAITING) {
                Thread.sleep(place.nextLookMs());
                place = sales.look(id, place.token());
            }
            if (place.status() != Place.Status.READY) {
                return;
            }
            Thread.sleep(ThreadLocalRandom.current().nextLong(1000, 4000));
            List<SaleBoard.Item> open = sales.board(id).items().stream().filter(i -> i.available() > 0).toList();
            if (!open.isEmpty()) {
                SaleBoard.Item pick = open.get(ThreadLocalRandom.current().nextInt(open.size()));
                sales.book(new BookingRequest(List.of(new BookingRequest.Segment(pick.flightId(), pick.bookingClass())),
                        List.of(GUEST), "010-0000-0000", null, null), place.token());
            }
        } catch (BookingException e) {
            // 그사이 매진됐거나 특가가 끝났다. 가짜 손님은 그냥 떠난다.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
