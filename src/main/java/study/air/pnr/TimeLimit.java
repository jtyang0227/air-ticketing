package study.air.pnr;

import java.time.Clock;
import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.WorkQueue;
import study.air.flight.SeatClass;

/** 발권 시한이 지난 예약을 거두고, 돌아온 좌석을 대기 손님에게 넘긴다. */
@Component
public class TimeLimit {
    private static final Logger log = LoggerFactory.getLogger(TimeLimit.class);

    private final PnrMapper pnrs;
    private final PnrService service;
    private final Waitlist waitlist;
    private final WorkQueue work;
    private final TransactionTemplate tx;
    private final Clock clock;

    TimeLimit(PnrMapper pnrs, PnrService service, Waitlist waitlist, WorkQueue work, TransactionTemplate tx, Clock clock) {
        this.pnrs = pnrs;
        this.service = service;
        this.waitlist = waitlist;
        this.work = work;
        this.tx = tx;
        this.clock = clock;
    }

    /** 한 건마다 트랜잭션을 따로 써서, 하나가 실패해도 나머지는 거둔다. */
    @Scheduled(fixedDelay = 10_000)
    public void run() {
        for (long id : pnrs.overdue(LocalDateTime.now(clock))) {
            try {
                tx.executeWithoutResult(s -> expire(id));
            } catch (RuntimeException e) {
                log.error("시한이 지난 예약 {}을 거두지 못했습니다. 다음 차례에 다시 합니다.", id, e);
            }
        }
        for (SeatClass seat : pnrs.openSeatsWithWaiting()) {
            try {
                tx.executeWithoutResult(s -> waitlist.offer(seat));
            } catch (RuntimeException e) {
                log.error("{}에 난 좌석을 대기 손님에게 주지 못했습니다. 다음 차례에 다시 합니다.", seat, e);
            }
        }
    }

    /** 다른 서버가 이미 잡고 있으면 건너뛴다. 찾은 뒤에 결제를 시작했을 수도 있으므로 잠근 다음 한 번 더 확인한다. */
    private void expire(long id) {
        Pnr.Row row = pnrs.lockIfFree(id);
        LocalDateTime now = LocalDateTime.now(clock);
        boolean waiting = row != null && (row.status() == Pnr.Status.HELD || row.status() == Pnr.Status.WAITLISTED);
        if (!waiting || !row.ticketingLimit().isBefore(now)) {
            return;
        }
        if (row.ticketingOption().equals("DELAY_TO_QUEUE")) {
            work.add(WorkQueue.Kind.TIME_LIMIT, id, "단체 예약 " + row.locator() + "의 발권 시한이 지났습니다. 하루 안에 처리하지 않으면 자동으로 취소됩니다.");
            pnrs.setLimit(id, now.plusDays(1), "DELAY_TO_CANCEL");
            return;
        }
        service.close(row, Pnr.Closing.TIME_LIMIT, pnrs.segments(id));
    }
}
