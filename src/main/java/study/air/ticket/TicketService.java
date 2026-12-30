package study.air.ticket;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.BookingException;
import study.air.common.FlightLine;
import study.air.common.NewId;
import study.air.fare.Fares;
import study.air.flight.SeatClass;
import study.air.payment.Payment;
import study.air.payment.PaymentMapper;
import study.air.payment.Refunds;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;

/**
 * 손님이 하는 발권, 부가서비스 사기, 무효, 환불, 재발행의 입구.
 * 돈을 받을 때는 돈을 먼저 받고 항공권을 만들며, 돌려줄 때는 항공권을 먼저 못 쓰게 하고 돈을 돌려준다.
 */
@Service
public class TicketService {
    /** 결제창이 준 카드 표와, 화면이 결제할 때마다 한 번 만드는 키. 같은 키로는 한 번만 결제한다. */
    public record Card(String token, String idempotencyKey) {
        String last4() {
            return token.substring(Math.max(0, token.length() - 4));
        }
    }

    private final TicketDesk desk;
    private final Extras extras;
    private final Checkout checkout;
    private final PaymentMapper payments;
    private final Refunds refunds;
    private final PnrService pnrs;
    private final PnrMapper pnrRows;
    private final Fares fares;
    private final FlightLine line;
    private final TransactionTemplate tx;
    private final Clock clock;
    /** 결제 회사의 답을 함께 기다릴 수 있는 자리. 결제 회사가 멈춰도 결제 손님이 서버의 접속을 다 차지하지 않게 한다. */
    private final Semaphore counter;

    TicketService(TicketDesk desk, Extras extras, Checkout checkout, PaymentMapper payments, Refunds refunds, PnrService pnrs, PnrMapper pnrRows, Fares fares,
                  FlightLine line, TransactionTemplate tx, Clock clock, @Value("${air.pay.at-once}") int atOnce) {
        this.desk = desk;
        this.extras = extras;
        this.checkout = checkout;
        this.payments = payments;
        this.refunds = refunds;
        this.pnrs = pnrs;
        this.pnrRows = pnrRows;
        this.fares = fares;
        this.line = line;
        this.tx = tx;
        this.clock = clock;
        this.counter = new Semaphore(atOnce);
    }

    /** 결제하고 발권한다. 돌아온 예약이 TICKETING이면 결제 결과를 아직 모르는 것이다. */
    public Pnr pay(String locator, String lastName, long total, Card card) {
        return atCounter(() -> payNow(locator, lastName, total, card));
    }

    private Pnr payNow(String locator, String lastName, long total, Card card) {
        Payment opened = tx.execute(s -> {
            Pnr.Row row = pnrs.lock(locator, lastName);
            if (alreadyAsked(row, total, card)) {
                return null;
            }
            PnrService.requireHeld(row.status());
            PnrService.requireFlying(pnrRows.segments(row.id()));
            if (row.ticketingLimit().isBefore(now())) {
                throw BookingException.conflict("TIME_LIMIT_PASSED", "발권 시한이 지난 예약입니다.");
            }
            PnrService.checkTotal(total, fares.stored(row.id()).total());
            return open(row, Payment.Purpose.ISSUE, total, card);
        });
        return finish(opened, card);
    }

    /** 발권한 예약에 수하물과 자리를 더 산다. total은 손님이 화면에서 본 금액이다. 같은 편의 자리는 한 번에 한 손님씩 고르게 서버 안에서 먼저 줄을 세운다. */
    public Pnr buyExtras(String locator, String lastName, List<Extras.Wish> wishes, boolean helpsAtExit, long total, Card card) {
        return atCounter(() -> {
            List<Long> withSeats = pnrs.segments(locator, lastName).stream()
                    .filter(s -> wishes.stream().anyMatch(w -> w.segmentNo() == s.segmentNo() && w.seatNo() != null)).map(Pnr.Segment::flightId).toList();
            Payment opened = line.through(withSeats, () -> tx.execute(s -> {
                Pnr.Row row = pnrs.lock(locator, lastName);
                if (alreadyAsked(row, total, card)) {
                    return null;
                }
                List<Extras.Item> items = extras.price(ticketed(row), wishes, helpsAtExit, now());
                PnrService.checkTotal(total, items.stream().mapToLong(Extras.Item::amount).sum());
                Payment payment = open(row, Payment.Purpose.EXTRA, total, card);
                extras.hold(row, items, payment.id());
                return payment;
            }));
            return finish(opened, card);
        });
    }

    /** 산 부가서비스 하나만 취소한다. 같은 번호를 다시 취소해도 돈은 한 번만 돌아간다. */
    public Pnr returnExtra(String locator, String lastName, String docNo) {
        return atCounter(() -> {
            List<Payment> cancels = tx.execute(s -> extras.giveBack(ticketed(pnrs.lock(locator, lastName)), docNo, now()));
            cancels.forEach(refunds::send);
            return pnrs.retrieve(locator, lastName);
        });
    }

    public List<Payment.Line> payments(String locator, String lastName) {
        return payments.lines(pnrs.idOf(locator, lastName));
    }

    /** 이미 무효로 한 예약을 다시 불러도 돈은 한 번만 돌아간다. */
    public Pnr voidTickets(String locator, String lastName) {
        return giveBack(locator, lastName, Pnr.Closing.VOID, row -> desk.voidAll(row, now()));
    }

    /** 지금 무효로 하면 돌려받는 돈. 무효로 할 수 없으면 그 까닭으로 멈춘다. */
    public long voidQuote(String locator, String lastName) {
        return tx.execute(s -> desk.voidQuote(ticketed(pnrs.lock(locator, lastName)), now()));
    }

    public RefundQuote refundQuote(String locator, String lastName) {
        return refundQuote(locator, lastName, now());
    }

    /** 그때 환불하면 돌려받는 돈. 수수료는 출발까지 남은 날에 따라 달라진다. */
    public RefundQuote refundQuote(String locator, String lastName, LocalDateTime at) {
        return tx.execute(s -> desk.refundQuote(ticketed(pnrs.lock(locator, lastName)), at));
    }

    /** expected는 손님이 화면에서 확인한 환불 금액이다. 그사이 규정 날짜가 바뀌었으면 멈춘다. */
    public Pnr refund(String locator, String lastName, long expected) {
        return giveBack(locator, lastName, Pnr.Closing.REFUND, row -> desk.refund(row, expected, now()));
    }

    public ReissueQuote reissueQuote(String locator, String lastName, int segmentNo, SeatClass to) {
        return tx.execute(s -> desk.reissueQuote(ticketed(pnrs.lock(locator, lastName)), segmentNo, to, now()));
    }

    /** 한 구간을 다른 편으로 바꾼다. 더 받을 돈이 있으면 결제까지 한 뒤에 새 항공권을 만든다. */
    public Pnr reissue(String locator, String lastName, int segmentNo, SeatClass to, long expectedCharge, Card card) {
        return atCounter(() -> reissueNow(locator, lastName, segmentNo, to, expectedCharge, card));
    }

    private Pnr reissueNow(String locator, String lastName, int segmentNo, SeatClass to, long expectedCharge, Card card) {
        List<Payment> cancels = new ArrayList<>();
        Payment opened = tx.execute(s -> {
            Pnr.Row row = pnrs.lock(locator, lastName);
            if (expectedCharge > 0 && alreadyAsked(row, expectedCharge, card)) {
                return null;
            }
            ReissueQuote quote = desk.reissueQuote(ticketed(row), segmentNo, to, now());
            PnrService.checkTotal(expectedCharge, quote.charge());
            if (quote.charge() <= 0) {
                cancels.addAll(desk.reissueNow(row, segmentNo, to, quote, now()));
                return null;
            }
            if (card == null) {
                throw BookingException.invalid("CARD_REQUIRED", "추가 요금을 결제할 카드가 필요합니다.");
            }
            Payment payment = open(row, Payment.Purpose.REISSUE, quote.charge(), card);
            desk.beginReissue(row, segmentNo, to, payment.id());
            return payment;
        });
        cancels.forEach(refunds::send);
        return expectedCharge > 0 ? finish(opened, card) : pnrs.retrieve(locator, lastName);
    }

    private Pnr giveBack(String locator, String lastName, Pnr.Closing reason, Function<Pnr.Row, List<Payment>> work) {
        return atCounter(() -> {
            List<Payment> cancels = tx.execute(s -> {
                Pnr.Row row = pnrs.lock(locator, lastName);
                return row.cancelReason() == reason ? List.<Payment>of() : work.apply(ticketed(row));
            });
            cancels.forEach(refunds::send);
            return pnrs.retrieve(locator, lastName);
        });
    }

    /** 결제 회사를 부르는 일은 자리가 있을 때만 시작한다. 자리가 없으면 기다리게 하지 않고 바로 알린다. */
    private <T> T atCounter(Supplier<T> work) {
        if (!counter.tryAcquire()) {
            throw BookingException.unavailable("PAYMENT_BUSY", "결제가 밀려 있어 이번에 누른 것은 보내지 않았습니다. 잠시 뒤에 다시 눌러 주세요.");
        }
        try {
            return work.get();
        } finally {
            counter.release();
        }
    }

    /** 같은 키로 이미 시작한 결제가 있는지 본다. 예약을 잠근 뒤에 보므로 동시에 온 두 번째 요청은 여기서 걸린다. */
    private boolean alreadyAsked(Pnr.Row row, long amount, Card card) {
        Payment before = card == null ? null : payments.findByKey(card.idempotencyKey());
        if (before == null) {
            return false;
        }
        if (before.pnrId() != row.id() || before.amount() != amount) {
            throw BookingException.invalid("KEY_REUSED", "다른 결제에 쓴 키입니다.");
        }
        return true;
    }

    private Payment open(Pnr.Row row, Payment.Purpose purpose, long amount, Card card) {
        NewId key = new NewId();
        payments.insertApprove(key, row.id(), purpose, amount, card.idempotencyKey(), card.last4(), now());
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETING);
        return payments.find(key.getId());
    }

    private Pnr finish(Payment opened, Card card) {
        if (opened != null) {
            checkout.ask(opened, card.token());
        }
        Payment payment = payments.findByKey(card.idempotencyKey());
        if (payment.status() == Payment.Status.FAILED) {
            throw BookingException.conflict("PAYMENT_FAILED", payment.reason());
        }
        if (payments.undone(payment.id())) {
            throw BookingException.conflict("ISSUE_FAILED", "항공권을 만들지 못해 결제를 취소했습니다. 돈은 빠져나가지 않습니다.");
        }
        return tx.execute(s -> pnrs.view(payment.pnrId()));
    }

    private static Pnr.Row ticketed(Pnr.Row row) {
        if (row.status() == Pnr.Status.TICKETING) {
            throw PnrService.paying();
        }
        if (row.status() != Pnr.Status.TICKETED) {
            throw BookingException.conflict("NOT_TICKETED", "항공권이 나온 예약이 아닙니다.");
        }
        return row;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }
}
