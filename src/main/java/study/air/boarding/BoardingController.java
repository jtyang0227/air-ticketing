package study.air.boarding;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import study.air.pnr.Pnr;
import study.air.staff.PrivacyLog;

@RestController
@RequestMapping("/api")
class BoardingController {
    /** helpsAtExit는 비상구 옆에 앉는 손님이 비상시에 승무원을 돕겠다고 한 것이다. 적지 않으면 돕겠다고 하지 않은 것으로 본다. */
    record Request(@NotNull String lastName, @NotEmpty @Size(max = 9) List<CheckIn.@NotNull @Valid Wish> seats, Boolean helpsAtExit) {
    }

    record Owner(@NotNull String lastName) {
    }

    record Scan(@NotNull String code) {
    }

    private final CheckIn checkIn;
    private final Gate gate;
    private final PrivacyLog log;

    BoardingController(CheckIn checkIn, Gate gate, PrivacyLog log) {
        this.checkIn = checkIn;
        this.gate = gate;
        this.log = log;
    }

    @GetMapping("/pnrs/{locator}/segments/{no}/seats")
    CheckIn.SeatMap seats(@PathVariable String locator, @PathVariable int no, @RequestParam String lastName) {
        return checkIn.seats(locator, lastName, no);
    }

    @PostMapping("/pnrs/{locator}/segments/{no}/check-in")
    Pnr checkIn(@PathVariable String locator, @PathVariable int no, @Valid @RequestBody Request request) {
        return checkIn.checkIn(locator, request.lastName(), no, request.seats(), Boolean.TRUE.equals(request.helpsAtExit()));
    }

    @PostMapping("/pnrs/{locator}/segments/{no}/check-in/undo")
    Pnr undo(@PathVariable String locator, @PathVariable int no, @Valid @RequestBody Owner request) {
        return checkIn.undo(locator, request.lastName(), no);
    }

    @GetMapping("/pnrs/{locator}/segments/{no}/passes")
    List<CheckIn.Pass> passes(@PathVariable String locator, @PathVariable int no, @RequestParam String lastName) {
        return checkIn.passes(locator, lastName, no);
    }

    @GetMapping("/gates/{flightId}")
    Gate.View gate(@PathVariable long flightId) {
        Gate.View view = gate.view(flightId);
        log.saw(PrivacyLog.Work.GATE, view.flight().label(), view.seats().size());
        return view;
    }

    @PostMapping("/gates/{flightId}/scan")
    Gate.Seat scan(@PathVariable long flightId, @Valid @RequestBody Scan request) {
        return gate.board(flightId, request.code());
    }
}
