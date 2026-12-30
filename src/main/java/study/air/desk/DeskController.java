package study.air.desk;

import static study.air.staff.PrivacyLog.Work.FIND;
import static study.air.staff.PrivacyLog.Work.OPEN;
import static study.air.staff.PrivacyLog.Work.PASSENGERS;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import study.air.flight.FlightMapper;
import study.air.staff.PrivacyLog;

/** 직원 화면이 쓰는 주소. 누가 무엇을 부를 수 있는지는 StaffSecurity에 있다. 손님의 이름이나 연락처를 주는 주소는 주기 전에 기록을 남긴다. */
@RestController
@RequestMapping("/api/desk")
class DeskController {
    record Seats(@NotBlank String bookingClass, @NotNull @Min(0) @Max(400) Integer capacity, @NotNull Long amount) {
        SeatControl.Plan plan() {
            return new SeatControl.Plan(bookingClass, capacity, amount);
        }
    }

    /** before는 고치기 전에 화면에서 본 값이다. */
    record Change(@NotEmpty @Size(max = 9) List<@NotNull @Valid Seats> before, @NotEmpty @Size(max = 9) List<@NotNull @Valid Seats> after) {
    }

    record NewSale(@NotBlank @Size(max = 40) String name, @NotNull LocalDateTime opensAt, @NotNull LocalDateTime closesAt, @NotNull @Min(1) @Max(1000) Integer admitLimit,
                   @NotNull @Min(1) @Max(200) Integer seats, @NotNull Long amount, @NotEmpty @Size(max = 60) List<@NotNull Long> flightIds) {
        SalePlan.Wish wish() {
            return new SalePlan.Wish(name, opensAt, closesAt, admitLimit, seats, amount, flightIds);
        }
    }

    record Opened(long id) {
    }

    private final Lookup lookup;
    private final SeatControl control;
    private final SalePlan sales;
    private final FlightMapper flights;
    private final PrivacyLog log;

    DeskController(Lookup lookup, SeatControl control, SalePlan sales, FlightMapper flights, PrivacyLog log) {
        this.lookup = lookup;
        this.control = control;
        this.sales = sales;
        this.flights = flights;
        this.log = log;
    }

    /** date는 떠나는 날이다. 이름이나 연락처 끝 네 자리로 찾을 때만 쓴다. */
    @GetMapping("/pnrs")
    Lookup.Result find(@RequestParam @Size(min = 1, max = 90) String q, @RequestParam LocalDate date) {
        Lookup.Result result = lookup.find(q, date);
        log.saw(FIND, result.found().stream().map(Lookup.Found::locator).collect(Collectors.joining(" ")), result.found().size());
        return result;
    }

    @GetMapping("/pnrs/{locator}")
    Lookup.Detail open(@PathVariable String locator) {
        Lookup.Detail detail = lookup.open(locator);
        log.saw(OPEN, detail.pnr().locator(), detail.pnr().passengers().size());
        return detail;
    }

    @GetMapping("/flights")
    List<SalePlan.Candidate> flights(@RequestParam String origin, @RequestParam String destination, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        return sales.candidates(origin, destination, from, to);
    }

    @GetMapping("/flights/{id}")
    FlightSheet flight(@PathVariable long id) {
        return control.sheet(id);
    }

    @GetMapping("/flights/{id}/passengers")
    List<Lookup.Boarder> passengers(@PathVariable long id) {
        List<Lookup.Boarder> boarders = lookup.boarders(id);
        if (!boarders.isEmpty()) {
            log.saw(PASSENGERS, flights.find(id).label(), boarders.size());
        }
        return boarders;
    }

    @PostMapping("/flights/{id}/classes")
    FlightSheet change(@PathVariable long id, @Valid @RequestBody Change request) {
        return control.change(id, request.before().stream().map(Seats::plan).toList(), request.after().stream().map(Seats::plan).toList());
    }

    @GetMapping("/sales")
    List<SalePlan.Row> sales() {
        return sales.list();
    }

    @PostMapping("/sales")
    @ResponseStatus(HttpStatus.CREATED)
    Opened openSale(@Valid @RequestBody NewSale request) {
        return new Opened(sales.open(request.wish()));
    }

    @PostMapping("/sales/{id}/close")
    void closeSale(@PathVariable long id) {
        sales.close(id);
    }
}
