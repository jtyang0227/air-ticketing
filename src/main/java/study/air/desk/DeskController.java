package study.air.desk;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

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

/** 직원 화면이 쓰는 주소. 이 프로젝트에는 로그인이 없어서, 서버를 내 컴퓨터에서만 연다(server.address). */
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

    DeskController(Lookup lookup, SeatControl control, SalePlan sales) {
        this.lookup = lookup;
        this.control = control;
        this.sales = sales;
    }

    /** date는 떠나는 날이다. 이름이나 연락처 끝 네 자리로 찾을 때만 쓴다. */
    @GetMapping("/pnrs")
    Lookup.Result find(@RequestParam @Size(min = 1, max = 90) String q, @RequestParam LocalDate date) {
        return lookup.find(q, date);
    }

    @GetMapping("/pnrs/{locator}")
    Lookup.Detail open(@PathVariable String locator) {
        return lookup.open(locator);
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
        return lookup.boarders(id);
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
