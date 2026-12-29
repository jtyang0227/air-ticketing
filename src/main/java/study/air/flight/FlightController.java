package study.air.flight;

import java.time.LocalDate;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FlightController {
    private final FlightService service;

    FlightController(FlightService service) {
        this.service = service;
    }

    @GetMapping("/api/flights")
    List<Availability> search(@RequestParam String origin, @RequestParam String destination,
                              @RequestParam LocalDate date, @RequestParam(defaultValue = "1") int seats) {
        return service.search(origin, destination, date, seats);
    }
}
