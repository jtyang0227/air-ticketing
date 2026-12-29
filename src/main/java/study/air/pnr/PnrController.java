package study.air.pnr;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import study.air.fare.Fares;
import study.air.fare.PassengerType;
import study.air.fare.Quote;
import study.air.flight.SeatClass;
import study.air.sale.SaleService;

@RestController
@RequestMapping("/api")
class PnrController {
    record CancelRequest(@NotNull String lastName) {
    }

    record ChangeRequest(@NotNull String lastName, @NotNull Long flightId, @NotNull String bookingClass) {
    }

    record QuoteRequest(@NotEmpty @Size(max = 4) List<BookingRequest.@NotNull @Valid Segment> segments,
                        @NotEmpty @Size(max = 18) List<@NotNull PassengerType> passengers) {
    }

    private final PnrService service;
    private final SaleService sales;
    private final Fares fares;

    PnrController(PnrService service, SaleService sales, Fares fares) {
        this.service = service;
        this.sales = sales;
        this.fares = fares;
    }

    /** 예약하기 직전에 지금 값을 항목까지 다시 매긴다. */
    @PostMapping("/quotes")
    Quote quote(@Valid @RequestBody QuoteRequest request) {
        return fares.quote(request.passengers(), request.segments().stream().map(BookingRequest.Segment::seat).toList());
    }

    @PostMapping("/pnrs")
    @ResponseStatus(HttpStatus.CREATED)
    Pnr book(@Valid @RequestBody BookingRequest request, @RequestHeader(name = "X-Line-Token", required = false) String lineToken,
             @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[A-Za-z0-9-]{8,64}") String key) {
        return sales.book(request, lineToken, key);
    }

    @GetMapping("/pnrs/{locator}")
    Pnr retrieve(@PathVariable String locator, @RequestParam String lastName) {
        return service.retrieve(locator, lastName);
    }

    /** 결제하기 전에 한 구간을 다른 편으로 바꾼다. */
    @PostMapping("/pnrs/{locator}/segments/{no}")
    Pnr change(@PathVariable String locator, @PathVariable int no, @Valid @RequestBody ChangeRequest request) {
        return service.changeSegment(locator, request.lastName(), no, new SeatClass(request.flightId(), request.bookingClass()));
    }

    @PostMapping("/pnrs/{locator}/cancel")
    Pnr cancel(@PathVariable String locator, @Valid @RequestBody CancelRequest request) {
        return service.cancel(locator, request.lastName());
    }
}
