package study.air.ticket;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.common.NewId;
import study.air.fare.FareItem;
import study.air.fare.FareRule;
import study.air.fare.Fares;
import study.air.flight.SeatClass;
import study.air.payment.Payment;
import study.air.payment.Refunds;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;
import study.air.pnr.Seats;

/** 항공권을 만들고, 없던 일로 하고, 돌려주고, 바꾼다. 모두 예약을 잠근 트랜잭션 안에서 부른다. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class TicketDesk {
    /** 결항이나 지연을 겪은 손님이 수수료 없이 바꿀 수 있는 날의 폭. 지금 편에서 앞뒤로 센다. */
    public static final int WAIVED_DAYS = 7;

    private final TicketMapper tickets;
    private final ExtraMapper extras;
    private final PnrService pnrs;
    private final PnrMapper pnrRows;
    private final Seats seats;
    private final Fares fares;
    private final Refunds refunds;

    TicketDesk(TicketMapper tickets, ExtraMapper extras, PnrService pnrs, PnrMapper pnrRows, Seats seats, Fares fares, Refunds refunds) {
        this.tickets = tickets;
        this.extras = extras;
        this.pnrs = pnrs;
        this.pnrRows = pnrRows;
        this.seats = seats;
        this.fares = fares;
        this.refunds = refunds;
    }

    /** 승객마다 항공권 한 장, 구간마다 쿠폰 한 장을 만든다. */
    void issue(Pnr.Row row, LocalDateTime now) {
        requirePaying(row);
        List<Pnr.Segment> segments = pnrRows.segments(row.id());
        if (!now.isBefore(segments.getFirst().leavesAt())) {
            throw new IllegalStateException(row.locator() + ": 이미 떠난 편이라 발권할 수 없습니다.");
        }
        PnrService.requireFlying(segments);
        Fares.Stored fare = fares.stored(row.id());
        tickets.issue(row.id(), fare.id(), now);
        tickets.openCoupons(row.id(), segments.stream().map(Pnr.Segment::segmentNo).toList());
        tickets.sell(row.id(), "ISSUE", fare.total(), now);
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETED);
    }

    /** 발권한 날에는 수수료 없이 없던 일로 할 수 있다. 부가서비스 값까지 낸 돈을 모두 돌려준다. */
    long voidQuote(Pnr.Row row, LocalDateTime now) {
        List<Pnr.Ticket> live = live(row);
        if (live.stream().anyMatch(t -> t.originalNo() != null)) {
            throw BookingException.conflict("VOID_REISSUED", "재발행한 항공권은 무효로 할 수 없습니다. 환불로 정리해야 합니다.");
        }
        if (!live.getFirst().issuedAt().toLocalDate().equals(now.toLocalDate())) {
            throw BookingException.conflict("VOID_DAY", "무효는 발권한 날에만 할 수 있습니다. 환불로 정리해야 합니다.");
        }
        if (openSegments(live).size() != pnrRows.segments(row.id()).size()) {
            throw BookingException.conflict("COUPON_USED", "이미 탑승한 구간이 있어 무효로 할 수 없습니다.");
        }
        return fares.stored(row.id()).total();
    }

    /** 돌려줄 결제 줄을 함께 적는다. */
    List<Payment> voidAll(Pnr.Row row, LocalDateTime now) {
        long paid = voidQuote(row, now);
        List<Pnr.Segment> segments = pnrRows.segments(row.id());
        tickets.markCoupons(row.id(), "VOID");
        tickets.markTickets(row.id(), "VOID");
        extras.giveBackAll(row.id(), segments.stream().map(Pnr.Segment::segmentNo).toList(), now);
        tickets.sell(row.id(), "VOID", -paid, now);
        pnrs.close(row, Pnr.Closing.VOID, segments);
        return refunds.request(row.id(), Payment.Purpose.VOID, paid);
    }

    /** 타지 않은 구간만 규정대로 계산한다. 부가서비스 값은 언제나, 결항이나 지연을 겪은 구간은 수수료까지 낸 돈을 모두 돌려준다. */
    RefundQuote refundQuote(Pnr.Row row, LocalDateTime now) {
        Set<Integer> open = openSegments(live(row));
        List<FareItem> items = fares.stored(row.id()).items();
        List<RefundQuote.Line> lines = new ArrayList<>();
        for (Pnr.Segment segment : pnrRows.segments(row.id())) {
            if (!open.contains(segment.segmentNo())) {
                continue;
            }
            for (FareItem fare : items) {
                if (fare.segmentNo() != segment.segmentNo() || fare.kind() != FareItem.Kind.FARE) {
                    continue;
                }
                boolean waived = segment.waived();
                FareRule rule = fares.rule(fare.code(), FareRule.REFUND, segment.leavesAt(), now);
                boolean allowed = waived || rule.allowed();
                long tax = beside(items, fare, i -> !i.extra() && (waived || i.refundable()));
                long extra = beside(items, fare, FareItem::extra);
                long fee = allowed && !waived ? Math.min(rule.fee(), fare.amount()) : 0;
                long refund = (allowed ? fare.amount() - fee : 0) + tax + extra;
                lines.add(new RefundQuote.Line(fare.passengerNo(), fare.segmentNo(), fare.code(), allowed, fare.amount(), fee, tax, extra, refund, waived));
            }
        }
        return new RefundQuote(lines.stream().mapToLong(RefundQuote.Line::refund).sum(), lines);
    }

    /** 이 운임과 같은 승객, 같은 구간의 다른 줄 가운데 조건에 맞는 것의 합. */
    private static long beside(List<FareItem> items, FareItem fare, Predicate<FareItem> what) {
        return items.stream().filter(i -> i.passengerNo() == fare.passengerNo() && i.segmentNo() == fare.segmentNo() && i.kind() != FareItem.Kind.FARE)
                .filter(what).mapToLong(FareItem::amount).sum();
    }

    List<Payment> refund(Pnr.Row row, long expected, LocalDateTime now) {
        RefundQuote quote = refundQuote(row, now);
        PnrService.checkTotal(expected, quote.total());
        Set<Integer> open = openSegments(live(row));
        tickets.markCoupons(row.id(), "RFND");
        tickets.markTickets(row.id(), "REFUNDED");
        extras.giveBackAll(row.id(), List.copyOf(open), now);
        tickets.sell(row.id(), "REFUND", -quote.total(), now);
        pnrs.close(row, Pnr.Closing.REFUND, pnrRows.segments(row.id()).stream().filter(s -> open.contains(s.segmentNo())).toList());
        return refunds.request(row.id(), Payment.Purpose.REFUND, quote.total());
    }

    ReissueQuote reissueQuote(Pnr.Row row, int segmentNo, SeatClass to, LocalDateTime now) {
        Set<Integer> open = openSegments(live(row));
        Pnr.Segment old = pnrs.replaceable(row.id(), segmentNo, to, now);
        if (!open.contains(segmentNo)) {
            throw BookingException.conflict("COUPON_USED", "이미 탑승한 구간은 바꿀 수 없습니다.");
        }
        Fares.Stored stored = fares.stored(row.id());
        if (old.waived() && pnrs.near(old, to, WAIVED_DAYS)) {
            return ReissueQuote.free(stored, segmentNo);
        }
        String basis = stored.items().stream().filter(i -> i.segmentNo() == segmentNo && i.kind() == FareItem.Kind.FARE).findFirst().orElseThrow().code();
        FareRule rule = fares.rule(basis, FareRule.REISSUE, old.leavesAt(), now);
        if (!rule.allowed()) {
            throw BookingException.conflict("REISSUE_NOT_ALLOWED", "이 운임은 지금 다른 편으로 바꿀 수 없습니다.");
        }
        List<FareItem> items = fares.requote(stored.movedFrom(segmentNo), pnrs.types(row.id()), segmentNo, to, rule.fee());
        return ReissueQuote.of(stored, segmentNo, items, rule.fee() * old.seats(), false);
    }

    /** 추가 요금을 결제하는 동안 새 편의 좌석을 먼저 잡아 둔다. */
    void beginReissue(Pnr.Row row, int segmentNo, SeatClass to, long paymentId) {
        seats.take(List.of(to), pnrRows.segments(row.id()).get(segmentNo - 1).seats());
        tickets.insertReissue(new NewId(), row.id(), segmentNo, to, paymentId);
    }

    void finishReissue(Pnr.Row row, Payment paid, LocalDateTime now) {
        requirePaying(row);
        TicketMapper.Pending pending = tickets.pendingReissue(paid.id());
        Pnr.Segment old = pnrRows.segments(row.id()).get(pending.segmentNo() - 1);
        ReissueQuote quote = reissueQuote(row, pending.segmentNo(), pending.to(), now);
        if (quote.charge() != paid.amount()) {
            throw new IllegalStateException(row.locator() + ": 결제하는 동안 재발행 금액이 바뀌었습니다.");
        }
        exchange(row, pending.segmentNo(), pending.to(), quote, now);
        seats.giveBack(List.of(old.seat()), old.seats());
        tickets.finishReissue(pending.id(), "DONE");
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETED);
    }

    void abandonReissue(Pnr.Row row, Payment refused) {
        TicketMapper.Pending pending = tickets.pendingReissue(refused.id());
        seats.giveBack(List.of(pending.to()), pnrRows.segments(row.id()).getFirst().seats());
        tickets.finishReissue(pending.id(), "FAILED");
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETED);
    }

    /** 더 받을 돈이 없을 때의 재발행. 남는 돈은 돌려준다. */
    List<Payment> reissueNow(Pnr.Row row, int segmentNo, SeatClass to, ReissueQuote quote, LocalDateTime now) {
        Pnr.Segment old = pnrRows.segments(row.id()).get(segmentNo - 1);
        seats.swap(old.seat(), to, old.seats());
        exchange(row, segmentNo, to, quote, now);
        return quote.charge() == 0 ? List.of() : refunds.request(row.id(), Payment.Purpose.REISSUE, -quote.charge());
    }

    /**
     * 결항한 구간을 우리가 다른 편으로 옮기고, 미리 산 자리가 있었으면 돌려줄 그 값을 준다. 운임은 산 그대로다. 새 편의 좌석은 부르는 쪽이 이미 잡았다.
     * 돌려줄 돈은 적어만 두고 PaymentRecovery가 보낸다. 결제 회사의 답을 기다리느라 다음 손님을 늦게 옮기지 않기 위해서다.
     */
    public long move(Pnr.Row row, int segmentNo, SeatClass to, LocalDateTime now) {
        ReissueQuote quote = ReissueQuote.free(fares.stored(row.id()), segmentNo);
        exchange(row, segmentNo, to, quote, now);
        refunds.request(row.id(), Payment.Purpose.REISSUE, quote.seatRefund());
        return quote.seatRefund();
    }

    /** 옛 항공권은 교환됨으로 남기고, 새 번호를 만들어 원래 번호를 적는다. 이미 탄 구간은 새 항공권에 넣지 않는다. */
    private void exchange(Pnr.Row row, int segmentNo, SeatClass to, ReissueQuote quote, LocalDateTime now) {
        List<Pnr.Ticket> old = live(row);
        List<Integer> open = openSegments(old).stream().sorted().toList();
        long fareId = fares.store(row.id(), quote.items(), now);
        tickets.markCoupons(row.id(), "EXCH");
        tickets.markTickets(row.id(), "EXCHANGED");
        old.forEach(t -> tickets.issueFrom(t.ticketNo(), fareId, now));
        pnrRows.changeSegment(row.id(), segmentNo, to);
        tickets.openCoupons(row.id(), open);
        extras.leaveSeats(row.id(), segmentNo, now);
        if (quote.charge() != 0) {
            tickets.sell(row.id(), "REISSUE", quote.charge(), now);
        }
    }

    private List<Pnr.Ticket> live(Pnr.Row row) {
        List<Pnr.Ticket> live = pnrs.view(row.id()).tickets().stream().filter(t -> t.status().equals("ISSUED")).toList();
        if (live.isEmpty()) {
            throw BookingException.conflict("NOT_TICKETED", "항공권이 없는 예약입니다.");
        }
        return live;
    }

    /** 아직 쓰지 않은 구간. 탑승 수속을 마친 구간이 있으면 멈추고, 하나도 남지 않았으면 할 일이 없다. */
    private static Set<Integer> openSegments(List<Pnr.Ticket> live) {
        List<Pnr.Coupon> coupons = live.stream().flatMap(t -> t.coupons().stream()).toList();
        if (coupons.stream().anyMatch(c -> c.status().equals("CKIN") || c.status().equals("LFTD"))) {
            throw BookingException.conflict("COUPON_CHECKED_IN", "탑승 수속을 마친 승객이 있습니다. 수속을 먼저 취소해야 합니다.");
        }
        Set<Integer> used = coupons.stream().filter(c -> !c.status().equals("OPEN")).map(Pnr.Coupon::segmentNo).collect(Collectors.toSet());
        Set<Integer> open = coupons.stream().map(Pnr.Coupon::segmentNo).filter(no -> !used.contains(no)).collect(Collectors.toSet());
        if (open.isEmpty()) {
            throw BookingException.conflict("COUPON_USED", "남은 구간이 없는 항공권입니다.");
        }
        return open;
    }

    static void requirePaying(Pnr.Row row) {
        if (row.status() != Pnr.Status.TICKETING) {
            throw new IllegalStateException(row.locator() + ": 결제를 기다리는 예약이 아닙니다(" + row.status() + ").");
        }
    }
}
