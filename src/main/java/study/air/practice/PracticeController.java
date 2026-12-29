package study.air.practice;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import study.air.flight.FlightMapper;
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
}
