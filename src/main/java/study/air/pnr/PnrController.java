package study.air.pnr;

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
import jakarta.validation.constraints.NotNull;
import study.air.sale.SaleService;

@RestController
@RequestMapping("/api/pnrs")
class PnrController {
    record CancelRequest(@NotNull String lastName) {
    }

    private final PnrService service;
    private final SaleService sales;

    PnrController(PnrService service, SaleService sales) {
        this.service = service;
        this.sales = sales;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Pnr book(@Valid @RequestBody BookingRequest request, @RequestHeader(name = "X-Line-Token", required = false) String lineToken) {
        return sales.book(request, lineToken);
    }

    @GetMapping("/{locator}")
    Pnr retrieve(@PathVariable String locator, @RequestParam String lastName) {
        return service.retrieve(locator, lastName);
    }

    @PostMapping("/{locator}/cancel")
    Pnr cancel(@PathVariable String locator, @Valid @RequestBody CancelRequest request) {
        return service.cancel(locator, request.lastName());
    }
}
