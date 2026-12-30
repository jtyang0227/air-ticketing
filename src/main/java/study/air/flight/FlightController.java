package study.air.flight;

import java.time.LocalDate;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FlightController {
    private final FlightService service;
    private final LowestFares lowest;

    FlightController(FlightService service, LowestFares lowest) {
        this.service = service;
        this.lowest = lowest;
    }

    /** 앞뒤로 가장 싼 날을 고르게 하는 달력. 매진된 날은 빠진다. */
    @GetMapping("/api/fares/calendar")
    List<LowestFares.Day> calendar(@RequestParam String origin, @RequestParam String destination, @RequestParam LocalDate from,
                                   @RequestParam(defaultValue = "31") int days) {
        return lowest.between(origin, destination, from, from.plusDays(Math.clamp(days, 1, 92) - 1L));
    }

    @GetMapping("/api/flights")
    List<Availability> search(@RequestParam String origin, @RequestParam String destination,
                              @RequestParam LocalDate date, @RequestParam(defaultValue = "1") int seats) {
        return service.search(origin, destination, date, seats);
    }

    @GetMapping("/api/planes")
    List<FlightService.Plane> planes() {
        return service.planes();
    }

    /** 운항 조회. 떠났거나 결항한 편도 나온다. */
    @GetMapping("/api/flights/status")
    List<FlightStatus> status(@RequestParam LocalDate date) {
        return service.status(date);
    }
}
