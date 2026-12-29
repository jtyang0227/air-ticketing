package study.air.disruption;

import java.time.LocalDate;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** 직원 화면의 운항 칸. 손님 예약을 처리하는 데 시간이 걸리므로 알린 것만 받고(202) 바로 답한다. */
@RestController
@RequestMapping("/api/operations")
class OperationsController {
    record Cancel(@NotNull Disruption.Reason reason) {
    }

    record Delay(@NotNull @Min(0) @Max(1439) Integer minutes, @NotNull Disruption.Reason reason) {
    }

    private final Disruptions disruptions;

    OperationsController(Disruptions disruptions) {
        this.disruptions = disruptions;
    }

    @GetMapping("/{date}")
    Operations day(@PathVariable LocalDate date) {
        return disruptions.on(date);
    }

    @PostMapping("/flights/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void cancel(@PathVariable long id, @Valid @RequestBody Cancel request) {
        disruptions.cancel(id, request.reason());
    }

    @PostMapping("/flights/{id}/delay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void delay(@PathVariable long id, @Valid @RequestBody Delay request) {
        disruptions.delay(id, request.minutes(), request.reason());
    }
}
