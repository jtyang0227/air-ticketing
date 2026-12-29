package study.air.practice;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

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
import study.air.common.BookingException;
import study.air.fare.PassengerType;
import study.air.flight.FlightMapper;
import study.air.pnr.BookingRequest;
import study.air.sale.Place;
import study.air.sale.SaleBoard;
import study.air.sale.SaleService;

/** 화면을 보여 주거나 속도를 잴 때 쓰는 연습용 기능. 내 컴퓨터에서만 켠다. */
@RestController
@RequestMapping("/api/practice")
@ConditionalOnBooleanProperty("air.practice")
class PracticeController {
    record NewSale(@Min(1) @Max(8) int flights, @Min(1) @Max(200) int seats, @Min(0) @Max(3600) int opensInSeconds,
                   @Min(1) @Max(1440) int minutes, @Min(1) @Max(1000) int admitLimit) {
    }

    record Crowd(@Min(1) @Max(3000) int people, @Min(1) @Max(60) int overSeconds) {
    }

    private final FlightMapper flights;
    private final SaleService sales;
    private final Clock clock;

    PracticeController(FlightMapper flights, SaleService sales, Clock clock) {
        this.flights = flights;
        this.sales = sales;
        this.clock = clock;
    }

    /** 특가 전용 임시편을 만들고, 몇 초 뒤에 열리는 특가를 하나 연다. */
    @PostMapping("/sales")
    SaleBoard openSale(@Valid @RequestBody NewSale request) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; ids.size() < request.flights(); i++) {
            LocalDate day = LocalDate.now(clock).plusDays(14 + i / 960);
            LocalDateTime departure = day.atTime(6, 0).plusMinutes(i % 960);
            String no = "ZX9" + String.format("%02d", ids.size() + 1);
            if (flights.addFlight(no, "GMP", "CJU", departure, departure.plusMinutes(70)) == 1) {
                long id = flights.findId(no, departure);
                flights.addInventory(id, "K", request.seats(), 19_900);
                ids.add(id);
            }
        }
        LocalDateTime opensAt = now.plusSeconds(request.opensInSeconds());
        long sale = sales.create("연습 특가", opensAt, opensAt.plusMinutes(request.minutes()), request.admitLimit(), "K", ids);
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
                        List.of(new BookingRequest.Passenger(PassengerType.ADULT, "GUEST", "PRACTICE", null, null)), "010-0000-0000", null, null), place.token());
            }
        } catch (BookingException e) {
            // 그사이 매진됐거나 특가가 끝났다. 가짜 손님은 그냥 떠난다.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
