package study.air.disruption;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.boarding.CheckIn;
import study.air.disruption.Disruption.Kind;
import study.air.disruption.Disruption.Outcome;
import study.air.disruption.DisruptionMapper.Seat;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;
import study.air.notice.Notices;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;
import study.air.ticket.TicketDesk;

/**
 * 결항하거나 늦어진 편의 예약을 먼저 예약한 순서로 하나씩 처리한다.
 * 할 일을 따로 적어 두지 않고 "그 편에 남아 있는데 아직 처리하지 않은 예약"을 그때그때 찾는다.
 * 그래서 도중에 서버가 꺼져도 남은 예약부터 이어지고, 결항과 엇갈려 뒤늦게 들어온 예약도 빠지지 않는다.
 */
@Component
public class Rebooking {
    /** 이만큼 늦어지면 손님에게 알린다. 찾는 SQL(DisruptionMapper.xml)도 이 숫자를 쓴다. */
    public static final int TOLD_DELAY = 30;
    /** 이만큼 늦어지면 수수료 없이 바꾸거나 모두 돌려받을 수 있다(이 가상 항공사의 규칙). */
    public static final int WAIVED_DELAY = 60;
    /** 원래 시각에서 이 안에 뜨는 편으로만 옮긴다. 더 늦은 편으로는 마음대로 옮기지 않고 손님이 고르게 한다. */
    private static final Duration WITHIN = Duration.ofHours(24);
    /** 알린 지 이만큼 지나지 않은 것은 3초마다 살피고, 나머지는 1분마다 살핀다. */
    private static final Duration JUST_ANNOUNCED = Duration.ofMinutes(10);
    private static final Logger log = LoggerFactory.getLogger(Rebooking.class);

    private record Done(Outcome outcome, Long toFlightId, String notice) {
    }

    private final DisruptionMapper disruptions;
    private final FlightMapper flights;
    private final PnrMapper pnrs;
    private final PnrService service;
    private final TicketDesk desk;
    private final CheckIn checkIn;
    private final Notices notices;
    private final TransactionTemplate tx;
    private final Clock clock;

    Rebooking(DisruptionMapper disruptions, FlightMapper flights, PnrMapper pnrs, PnrService service, TicketDesk desk, CheckIn checkIn,
              Notices notices, TransactionTemplate tx, Clock clock) {
        this.disruptions = disruptions;
        this.flights = flights;
        this.pnrs = pnrs;
        this.service = service;
        this.desk = desk;
        this.checkIn = checkIn;
        this.notices = notices;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 3_000)
    public void runJustAnnounced() {
        run(LocalDateTime.now(clock).minus(JUST_ANNOUNCED));
    }

    /**
     * 결제가 늦게 끝난 예약이나, 서버가 모두 꺼져 있는 동안 남은 예약까지 찾는다.
     * 앞으로 떠날 편의 결항을 모두 살피는데 2천 건쯤 쌓이면 한 번에 0.4초가 걸려서 1분에 한 번만 한다.
     */
    @Scheduled(fixedDelay = 60_000)
    public void run() {
        run(null);
    }

    private void run(LocalDateTime since) {
        for (Disruption d : disruptions.unfinished(LocalDateTime.now(clock), since)) {
            for (long pnrId : disruptions.untouched(d)) {
                try {
                    if (!tx.execute(s -> handle(d, pnrId))) {
                        break;
                    }
                } catch (RuntimeException e) {
                    log.error("결항이나 지연 {}에서 예약 {}을 처리하지 못했습니다. 다음 차례에 다시 합니다.", d.id(), pnrId, e);
                }
            }
        }
    }

    /** 다른 서버가 이 편을 맡고 있으면 false. 예약은 찾은 뒤에 바뀌었을 수 있으므로 잠근 다음 다시 확인한다. */
    private boolean handle(Disruption d, long pnrId) {
        if (disruptions.lockIfFree(d.id()) == null) {
            return false;
        }
        Pnr.Row row = pnrs.lock(pnrId);
        List<Pnr.Segment> segments = pnrs.segments(pnrId);
        Pnr.Segment segment = segments.stream().filter(s -> s.flightId() == d.flightId()).findFirst().orElse(null);
        if (segment == null || disruptions.handled(d.id(), pnrId)) {
            return true;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Done done = d.kind() == Kind.CANCEL ? cancelled(d, row, segment, segments, now) : delayed(d, row, segment, segments, now);
        if (done != null) {
            long notice = notices.add(pnrId, d.flightId(), done.notice());
            disruptions.handle(d.id(), pnrId, segment.segmentNo(), done.outcome(), done.toFlightId(), notice, now);
        }
        return true;
    }

    private Done cancelled(Disruption d, Pnr.Row row, Pnr.Segment lost, List<Pnr.Segment> segments, LocalDateTime now) {
        return switch (row.status()) {
            case WAITLISTED, HELD -> {
                service.close(row, Pnr.Closing.DISRUPTION, segments);
                yield new Done(Outcome.CLOSED, null, Wording.closed(d, row, lost));
            }
            case TICKETED -> {
                checkIn.forget(row.id(), lost.flightId());
                Done moved = move(d, row, lost, segments, now);
                pnrs.waive(row.id(), now);
                yield moved != null ? moved : new Done(Outcome.CHOICE, null, Wording.choice(d, row, lost));
            }
            case TICKETING, CANCELLED -> null;
        };
    }

    /** 일행을 나누지 않고 가장 이른 편으로 옮긴다. 그사이 좌석이 팔렸으면 다음 편을 본다. */
    private Done move(Disruption d, Pnr.Row row, Pnr.Segment lost, List<Pnr.Segment> segments, LocalDateTime now) {
        for (Seat seat : disruptions.seatsFor(lost, now.plus(FlightService.SALES_CLOSE), lost.departureAt().plus(WITHIN))) {
            if (fits(seat, lost, segments) && flights.takeSeats(seat.flightId(), seat.bookingClass(), lost.seats()) == 1) {
                long seatRefund = desk.move(row, lost.segmentNo(), seat.seat(), now);
                return new Done(Outcome.MOVED, seat.flightId(), Wording.moved(d, row, lost, seat, seatRefund));
            }
        }
        return null;
    }

    /** 앞 구간에서 내린 뒤에 떠나고 다음 구간이 떠나기 전에 내려야 한다. 함께 결항한 구간은 어차피 옮겨지므로 보지 않는다. */
    private static boolean fits(Seat seat, Pnr.Segment lost, List<Pnr.Segment> segments) {
        return segments.stream().filter(s -> !s.cancelled()).allMatch(s ->
                s.segmentNo() < lost.segmentNo() ? seat.leavesAt().isAfter(s.landsAt())
                        : s.segmentNo() == lost.segmentNo() || s.leavesAt().isAfter(seat.landsAt()));
    }

    private Done delayed(Disruption d, Pnr.Row row, Pnr.Segment late, List<Pnr.Segment> segments, LocalDateTime now) {
        if (row.status() != Pnr.Status.HELD && row.status() != Pnr.Status.TICKETED) {
            return null;
        }
        Pnr.Segment missed = segments.stream().filter(s -> s.segmentNo() == late.segmentNo() + 1 && !s.cancelled()
                && !s.leavesAt().isAfter(late.landsAt())).findFirst().orElse(null);
        boolean waived = row.status() == Pnr.Status.TICKETED && (late.delayMinutes() >= WAIVED_DELAY || missed != null);
        if (waived) {
            pnrs.waive(row.id(), now);
        }
        return new Done(Outcome.TOLD, null, Wording.late(d, row, late, missed, waived));
    }
}
