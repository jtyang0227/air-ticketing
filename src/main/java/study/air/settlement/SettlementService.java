package study.air.settlement;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.WorkQueue;
import study.air.settlement.Settlement.Difference;
import study.air.settlement.Settlement.Reason;

@Service
public class SettlementService {
    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    private final SettlementMapper settlements;
    private final WorkQueue work;
    private final Clock clock;

    SettlementService(SettlementMapper settlements, WorkQueue work, Clock clock) {
        this.settlements = settlements;
        this.work = work;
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
        for (SettlementMapper.Unsold u : settlements.salesDifferent(from, to)) {
            differences.add(new Difference(Reason.SALES, null, u.locator(), u.sold(), u.paid(), from));
        }
        return new Settlement(date, settlements.paid(from, to), settlements.company(from, to), settlements.sold(from), differences);
    }

    /** 날마다 새벽에 어제를 맞춰 보고, 어긋난 거래를 직원 목록에 올린다. */
    @Scheduled(cron = "0 10 2 * * *", zone = "Asia/Seoul")
    void closeYesterday() {
        close(LocalDate.now(clock).minusDays(1));
    }

    @Transactional
    public Settlement close(LocalDate date) {
        Settlement day = of(date);
        for (Difference d : day.differences()) {
            if (d.reason() != Reason.OTHER_DAY) {
                work.add(WorkQueue.Kind.PAYMENT, null, "%s 정산: %s, 주문번호 %s, 예약 %s, 우리 %,d원, 상대 %,d원".formatted(date, d.reason(),
                        d.orderNo() == null ? "없음" : d.orderNo(), d.locator() == null ? "없음" : d.locator(), d.ours(), d.company()));
            }
        }
        log.info("{} 정산: 어긋난 거래 {}건", date, day.differences().size());
        return day;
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
