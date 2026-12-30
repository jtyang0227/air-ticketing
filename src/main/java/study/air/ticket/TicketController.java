package study.air.ticket;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import study.air.fare.FareConditions;
import study.air.fare.Fares;
import study.air.flight.SeatClass;
import study.air.payment.Payment;
import study.air.pnr.Pnr;

@RestController
@RequestMapping("/api")
class TicketController {
    private static final String TOKEN = "[A-Za-z0-9-]{8,64}";

    record Pay(@NotNull String lastName, @NotNull Long total, @NotNull @Pattern(regexp = TOKEN) String cardToken) {
    }

    record Owner(@NotNull String lastName) {
    }

    record Refund(@NotNull String lastName, @NotNull Long expectedRefund) {
    }

    record Reissue(@NotNull String lastName, @NotNull Long flightId, @NotNull String bookingClass, @NotNull Long expectedCharge,
                   @Pattern(regexp = TOKEN) String cardToken) {
    }

    /** helpsAtExit는 비상구 옆을 고른 손님이 비상시에 승무원을 돕겠다고 확인한 것이다. */
    record Buy(@NotNull String lastName, @NotEmpty @Size(max = 36) List<Extras.@NotNull @Valid Wish> items, boolean helpsAtExit, @NotNull Long expectedTotal,
               @NotNull @Pattern(regexp = TOKEN) String cardToken) {
    }

    /** 지금 무효로 하면 돌려받는 돈. */
    record VoidQuote(long total) {
    }

    private final TicketService tickets;
    private final Fares fares;

    TicketController(TicketService tickets, Fares fares) {
        this.tickets = tickets;
        this.fares = fares;
    }

    @GetMapping("/fare-rules")
    FareConditions conditions() {
        return fares.conditions();
    }

    @PostMapping("/pnrs/{locator}/payment")
    ResponseEntity<Pnr> pay(@PathVariable String locator, @RequestHeader("Idempotency-Key") @Pattern(regexp = TOKEN) String key,
                            @Valid @RequestBody Pay request) {
        return answer(tickets.pay(locator, request.lastName(), request.total(), new TicketService.Card(request.cardToken(), key)));
    }

    /** 추가 수하물과 사전 좌석을 산다. */
    @PostMapping("/pnrs/{locator}/extras")
    ResponseEntity<Pnr> buyExtras(@PathVariable String locator, @RequestHeader("Idempotency-Key") @Pattern(regexp = TOKEN) String key,
                                  @Valid @RequestBody Buy request) {
        return answer(tickets.buyExtras(locator, request.lastName(), request.items(), request.helpsAtExit(), request.expectedTotal(),
                new TicketService.Card(request.cardToken(), key)));
    }

    @PostMapping("/pnrs/{locator}/extras/{docNo}/cancel")
    Pnr returnExtra(@PathVariable String locator, @PathVariable String docNo, @Valid @RequestBody Owner request) {
        return tickets.returnExtra(locator, request.lastName(), docNo);
    }

    /** 확인증에 적을 결제 내역. */
    @GetMapping("/pnrs/{locator}/payments")
    List<Payment.Line> payments(@PathVariable String locator, @RequestParam String lastName) {
        return tickets.payments(locator, lastName);
    }

    @GetMapping("/pnrs/{locator}/void")
    VoidQuote voidQuote(@PathVariable String locator, @RequestParam String lastName) {
        return new VoidQuote(tickets.voidQuote(locator, lastName));
    }

    @PostMapping("/pnrs/{locator}/void")
    Pnr voidTickets(@PathVariable String locator, @Valid @RequestBody Owner request) {
        return tickets.voidTickets(locator, request.lastName());
    }

    @GetMapping("/pnrs/{locator}/refund")
    RefundQuote refundQuote(@PathVariable String locator, @RequestParam String lastName) {
        return tickets.refundQuote(locator, lastName);
    }

    @PostMapping("/pnrs/{locator}/refund")
    Pnr refund(@PathVariable String locator, @Valid @RequestBody Refund request) {
        return tickets.refund(locator, request.lastName(), request.expectedRefund());
    }

    @GetMapping("/pnrs/{locator}/segments/{no}/reissue")
    ReissueQuote reissueQuote(@PathVariable String locator, @PathVariable int no, @RequestParam String lastName, @RequestParam long flightId,
                              @RequestParam String bookingClass) {
        return tickets.reissueQuote(locator, lastName, no, new SeatClass(flightId, bookingClass));
    }

    @PostMapping("/pnrs/{locator}/segments/{no}/reissue")
    ResponseEntity<Pnr> reissue(@PathVariable String locator, @PathVariable int no,
                                @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = TOKEN) String key,
                                @Valid @RequestBody Reissue request) {
        TicketService.Card card = key == null || request.cardToken() == null ? null : new TicketService.Card(request.cardToken(), key);
        return answer(tickets.reissue(locator, request.lastName(), no, new SeatClass(request.flightId(), request.bookingClass()),
                request.expectedCharge(), card));
    }

    /** 결제 결과를 아직 모르면 성공(200)이라고 하지 않고 202를 준다. */
    private static ResponseEntity<Pnr> answer(Pnr pnr) {
        return ResponseEntity.status(pnr.status() == Pnr.Status.TICKETING ? HttpStatus.ACCEPTED : HttpStatus.OK).body(pnr);
    }
}
