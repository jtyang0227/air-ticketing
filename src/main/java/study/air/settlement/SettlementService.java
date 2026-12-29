package study.air.settlement;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.boarding.Gate;
import study.air.common.BookingException;
import study.air.common.WorkQueue;
import study.air.fare.FareItem;
import study.air.settlement.Settlement.Difference;
import study.air.settlement.Settlement.Reason;
import study.air.settlement.SettlementMapper.Closing;

/** 하루의 돈을 맞춰 보고, 태운 만큼을 매출로 넘기고, 하루를 닫는다. */
@Service
public class SettlementService {
    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);
    /** 자정 직전에 시작한 거래가 모두 끝나기를 기다리는 시간. 이 전에 닫으면 닫은 날에 거래가 뒤늦게 끼어든다. */
    private static final Duration LAST_DEALS = Duration.ofMinutes(10);
    /** 하루를 닫는 데 걸려도 되는 시간(초). 손님이 기다리는 일이 아니므로 다른 트랜잭션보다 길게 둔다. 18,000명이 떠난 날은 2초쯤 걸렸다. */
    private static final int LONGEST = 600;
    /** 닫은 날이 하나도 없으면 처음부터 센다. */
    private static final LocalDateTime BEGINNING = LocalDate.EPOCH.atStartOfDay();

    private final SettlementMapper settlements;
    private final Gate gate;
    private final WorkQueue work;
    private final TransactionTemplate tx;
    private final Clock clock;

    SettlementService(SettlementMapper settlements, Gate gate, WorkQueue work, TransactionTemplate tx, Clock clock) {
        this.settlements = settlements;
        this.gate = gate;
        this.work = work;
        this.tx = new TransactionTemplate(tx.getTransactionManager());
        this.tx.setTimeout(LONGEST);
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Settlement of(LocalDate date) {
        LocalDateTime from = date.atStartOfDay();
        LocalDateTime to = from.plusDays(1);
        List<Difference> differences = new ArrayList<>();
        for (SettlementMapper.Pair pair : settlements.different(from, to)) {
            differences.add(new Difference(reason(pair), pair.orderNo(), pair.locator(), "DONE".equals(pair.ourStatus()) ? pair.ours() : 0,
                    pair.company() == null ? 0 : pair.company(), pair.companyTime() == null ? pair.ourTime() : pair.companyTime()));
        }
        Set<Long> told = new HashSet<>();
        for (SettlementMapper.Unsold u : settlements.salesDifferent(from, to)) {
            told.add(u.pnrId());
            differences.add(new Difference(Reason.SALES, null, u.locator(), u.sold(), u.paid(), from));
        }
        LocalDateTime closedAt = settlements.closedAt(from);
        if (closedAt == null) {   // 매출 기록은 닫은 뒤에 바뀌지 않으므로 닫을 때 한 번만 센다
            for (SettlementMapper.Unused u : settlements.unusedDifferent(from)) {
                if (!told.contains(u.pnrId())) {   // 판매 기록이 틀리면 맡아 둔 돈도 틀린다. 까닭은 하나이므로 한 번만 알린다
                    differences.add(new Difference(Reason.UNUSED, null, u.locator(), u.held(), u.unused(), from));
                }
            }
        }
        List<Settlement.Sold> sold = settlements.sold(from);
        List<Settlement.Earned> earned = settlements.earned(from);
        long before = heldBefore(from);
        long after = before + sold.stream().mapToLong(Settlement.Sold::amount).sum() - earned.stream().mapToLong(e -> e.amount() + e.airport()).sum();
        return new Settlement(date, settlements.paid(from, to), settlements.company(from, to), sold, new Settlement.Held(before, earned, after), differences,
                closedAt, settlements.nextToClose());
    }

    /** 전날까지 맡아 둔 돈. 닫을 때 적어 둔 잔액에서 이어 가고, 그 뒤로 닫지 못한 날만 다시 더한다. */
    private long heldBefore(LocalDateTime from) {
        Closing last = settlements.closingBefore(from);
        LocalDateTime start = last == null ? BEGINNING : after(last);
        return (last == null ? 0 : last.held()) + (start.isBefore(from) ? settlements.moved(start, from) : 0);
    }

    /** 새벽 2시 10분부터 한 시간마다 어제까지 닫는다. 밤에 서버가 꺼져 있었으면 켜진 뒤에 닫고, 이미 닫았으면 할 일이 없다. */
    @Scheduled(cron = "0 10 2-23 * * *", zone = "Asia/Seoul")
    void closeYesterday() {
        closeUntil(LocalDate.now(clock).minusDays(1));
    }

    /** 아직 닫지 않은 날부터 이날까지 차례로 닫는다. 맞지 않는 날이 있으면 그날부터는 열어 두고 어긋난 거래만 알린다. */
    public Settlement closeUntil(LocalDate date) {
        if (!over(date, LocalDateTime.now(clock))) {
            throw BookingException.conflict("DAY_NOT_OVER", "아직 끝나지 않은 날은 닫을 수 없습니다.");
        }
        gate.closeDeparted();
        for (LocalDate day = settlements.nextToClose(); day != null && !day.isAfter(date); day = day.plusDays(1)) {
            LocalDate one = day;
            tx.executeWithoutResult(s -> close(one));
        }
        return of(date);
    }

    /** 떠난 편과 환불에서 매출이 된 돈을 넘기고, 어긋난 것이 없으면 그날까지 맡아 둔 돈을 적어 하루를 닫는다. 어긋난 거래는 직원 목록에 올린다. */
    @Transactional(timeout = LONGEST)
    public Settlement close(LocalDate date) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime from = date.atStartOfDay();
        LocalDateTime to = from.plusDays(1);
        settlements.lockClosings();   // 서버 두 대가 같은 날을 함께 닫지 않게
        if (settlements.closedAt(from) != null) {
            return of(date);
        }
        // 탑승을 마무리했는지는 매출을 넘기기 전에 묻는다. 넘긴 다음에 물으면, 그 사이에 마무리된 편의 손님을 빠뜨린 채 닫을 수 있다.
        boolean ready = over(date, now) && date.equals(settlements.nextToClose()) && !gate.unfinished(to);
        if (ready) {
            settlements.forget(from);   // 지난번에 맞지 않아 닫지 못했으면, 그사이 고친 것까지 처음부터 다시 센다
            settlements.earnDeparted(from, to, FareItem.AIRPORT_FEE, now);
            settlements.earnRefunded(from, now);
        }
        Settlement day = of(date);
        List<Difference> urgent = day.differences().stream().filter(d -> d.reason() != Reason.OTHER_DAY).toList();
        for (Difference d : urgent) {
            work.add(WorkQueue.Kind.PAYMENT, null, "%s 정산: %s%s%s, %,d원과 %,d원".formatted(date, d.reason().text,
                    d.locator() == null ? "" : ", 예약 " + d.locator(), d.orderNo() == null ? "" : ", 주문번호 " + d.orderNo(), d.ours(), d.company()));
        }
        if (ready && urgent.isEmpty()) {
            settlements.insertClosing(from, day.held().after(), now);
            work.doneAll(date + " 정산:");
            log.info("{} 정산을 닫음: 맡아 둔 돈 {}원", date, day.held().after());
            return of(date);
        }
        log.info("{} 정산: 어긋난 거래 {}건, 아직 닫지 않음", date, day.differences().size());
        return day;
    }

    private static boolean over(LocalDate date, LocalDateTime now) {
        return !now.isBefore(date.plusDays(1).atStartOfDay().plus(LAST_DEALS));
    }

    private static LocalDateTime after(Closing last) {
        return last.businessDate().plusDays(1).atStartOfDay();
    }

    private static Reason reason(SettlementMapper.Pair pair) {
        boolean ours = "DONE".equals(pair.ourStatus());
        if (!ours) {
            return Reason.ONLY_COMPANY;
        }
        if (pair.company() == null) {
            return Reason.ONLY_OURS;
        }
        return pair.ours().equals(pair.company()) ? Reason.OTHER_DAY : Reason.AMOUNT;
    }
}
