package study.air.pnr;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.stereotype.Component;

import study.air.common.WorkQueue;
import study.air.fare.Fares;
import study.air.flight.FlightMapper;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;

/** 취소표를 기다리는 예약. 구간이 하나인 예약만 받는다. */
@Component
public class Waitlist {
    /** 대기에서 확정되면 손님이 화면을 보고 있지 않으므로, 운임의 시한 대신 두 시간을 준다. */
    public static final Duration HOLD = Duration.ofHours(2);
    /** 출발이 이만큼 남을 때까지 확정되지 않으면 대기를 거둔다. */
    public static final Duration CLOSE = Duration.ofHours(3);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final PnrMapper pnrs;
    private final FlightMapper flights;
    private final Fares fares;
    private final WorkQueue work;
    private final Clock clock;

    public Waitlist(PnrMapper pnrs, FlightMapper flights, Fares fares, WorkQueue work, Clock clock) {
        this.pnrs = pnrs;
        this.flights = flights;
        this.fares = fares;
        this.work = work;
        this.clock = clock;
    }

    /** 먼저 온 순서로 본다. 인원이 남은 좌석보다 많으면 좌석을 놀리지 않고 다음 손님에게 준다. */
    public void offer(SeatClass seat) {
        for (long id : pnrs.waiting(seat.flightId(), seat.bookingClass())) {
            Pnr.Row row = pnrs.lockIfFree(id);
            if (row == null || row.status() != Pnr.Status.WAITLISTED) {
                continue;
            }
            Pnr.Segment segment = pnrs.segments(id).getFirst();
            if (flights.takeSeats(seat.flightId(), seat.bookingClass(), segment.seats()) == 1) {
                confirm(row, seat, segment.departureAt());
            }
        }
    }

    private void confirm(Pnr.Row row, SeatClass seat, LocalDateTime departure) {
        LocalDateTime now = LocalDateTime.now(clock);
        var types = pnrs.passengers(row.id()).stream().map(Pnr.Passenger::type).toList();
        fares.store(row.id(), fares.quote(types, List.of(seat)).items(), now);
        LocalDateTime limit = earlier(now.plus(HOLD), departure.minus(FlightService.SALES_CLOSE));
        pnrs.confirm(row.id(), limit);
        work.add(WorkQueue.Kind.WAITLIST_CONFIRMED, row.id(), "대기 예약 " + row.locator() + "이 확정됐습니다. " + limit.format(TIME) + "까지 결제하도록 알려 주세요.");
    }

    static LocalDateTime earlier(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? a : b;
    }
}
