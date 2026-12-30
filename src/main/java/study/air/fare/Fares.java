package study.air.fare;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import study.air.common.BookingException;
import study.air.common.NewId;
import study.air.flight.SeatClass;

/** 값을 매기고 저장한다. 값은 언제나 서버가 매기고, 화면이 보낸 금액은 비교에만 쓴다. */
@Service
public class Fares {
    /** 예약에 지금 저장된 값. */
    public record Stored(long id, long total, List<FareItem> items) {
        /** 한 구간을 다른 편으로 바꾸면 산 자리는 새 편에 없으므로 남는 값에서 뺀다. 산 수하물은 새 편으로 따라간다. */
        public List<FareItem> movedFrom(int segmentNo) {
            return FareItem.withoutSeat(items, segmentNo);
        }
    }

    private final FareMapper fares;

    public Fares(FareMapper fares) {
        this.fares = fares;
    }

    public Quote quote(List<PassengerType> passengers, List<SeatClass> segments) {
        List<FareItem> items = new ArrayList<>();
        int minutes = Integer.MAX_VALUE;
        for (int s = 0; s < segments.size(); s++) {
            FareMapper.ClassFare fare = classFare(segments.get(s));
            items.addAll(price(passengers, s + 1, fare));
            minutes = Math.min(minutes, fare.ticketingMinutes());
        }
        return new Quote(FareItem.total(items), items, minutes);
    }

    /** 한 구간을 다른 편으로 바꿀 때의 새 값. 예매수수료와 산 수하물은 그대로 두고, 변경 수수료를 더한다. */
    public List<FareItem> requote(List<FareItem> old, List<PassengerType> passengers, int segmentNo, SeatClass to, long changeFee) {
        List<FareItem> items = new ArrayList<>();
        for (FareItem item : old) {
            if (item.segmentNo() != segmentNo || (item.kind() == FareItem.Kind.FEE && !item.code().equals(FareItem.CHANGE_FEE))) {
                items.add(item);
            }
        }
        price(passengers, segmentNo, classFare(to)).stream().filter(i -> i.kind() != FareItem.Kind.FEE).forEach(items::add);
        for (int p = 1; p <= passengers.size(); p++) {
            int no = p;
            long paidBefore = old.stream().filter(i -> i.passengerNo() == no && i.segmentNo() == segmentNo && i.code().equals(FareItem.CHANGE_FEE))
                    .mapToLong(FareItem::amount).sum();
            long fee = paidBefore + (passengers.get(p - 1).seated() ? changeFee : 0);
            if (fee > 0) {
                items.add(new FareItem(p, segmentNo, FareItem.CHANGE_FEE, FareItem.Kind.FEE, fee, false));
            }
        }
        return items;
    }

    public long store(long pnrId, List<FareItem> items, LocalDateTime now) {
        NewId key = new NewId();
        fares.store(key, pnrId, FareItem.total(items), now);
        fares.storeItems(key.getId(), items);
        return key.getId();
    }

    /** 여정이 바뀔 때마다 새로 저장하므로 가장 나중 것이 지금 값이다. 대기 예약이면 null이다. */
    public Stored stored(long pnrId) {
        FareMapper.Latest latest = fares.latest(pnrId);
        return latest == null ? null : new Stored(latest.id(), latest.total(), fares.items(latest.id()));
    }

    /** 출발까지 남은 날로 규정을 고른다. 이미 떠난 편이면 출발한 뒤의 규정을 쓴다. */
    public FareRule rule(String fareBasis, String category, LocalDateTime departure, LocalDateTime now) {
        long days = now.isBefore(departure) ? ChronoUnit.DAYS.between(now.toLocalDate(), departure.toLocalDate()) : -1;
        return fares.rule(fareBasis, category, days);
    }

    public FareConditions conditions() {
        List<FareRule> rules = fares.rules();
        return new FareConditions(fares.brands().stream().map(b -> new FareConditions.Product(b.bookingClass(), b.name(), b.childPercent(),
                b.ticketingMinutes(), b.bagKg(), lines(rules, b.fareBasis(), FareRule.REFUND), lines(rules, b.fareBasis(), FareRule.REISSUE))).toList(),
                fares.surcharges());
    }

    /** 남은 날이 많은 줄부터 온다. 첫 줄이 곧 마지막 줄이면 날짜와 상관없는 규정이다. */
    private static List<FareConditions.Line> lines(List<FareRule> rules, String fareBasis, String category) {
        List<FareConditions.Line> lines = new ArrayList<>();
        int above = Integer.MAX_VALUE;
        for (FareRule r : rules) {
            if (!r.fareBasis().equals(fareBasis) || !r.category().equals(category)) {
                continue;
            }
            String when = r.minDays() > 0 ? "출발 " + r.minDays() + "일 전까지"
                    : r.minDays() == 0 ? (lines.isEmpty() ? "출발할 때까지" : "출발 " + (above - 1) + "일 전부터 출발할 때까지")
                    : lines.isEmpty() ? "언제나" : "출발한 뒤";
            lines.add(new FareConditions.Line(when, r.allowed(), r.fee()));
            above = r.minDays();
        }
        return lines;
    }

    private FareMapper.ClassFare classFare(SeatClass seat) {
        FareMapper.ClassFare fare = fares.classFare(seat.flightId(), seat.bookingClass());
        if (fare == null) {
            throw BookingException.notFound("CLASS_NOT_FOUND", "그 편에는 " + seat.bookingClass() + " 등급이 없습니다.");
        }
        return fare;
    }

    private List<FareItem> price(List<PassengerType> passengers, int segmentNo, FareMapper.ClassFare fare) {
        List<FareItem> items = new ArrayList<>();
        List<FareMapper.Surcharge> surcharges = fares.surcharges();
        for (int p = 1; p <= passengers.size(); p++) {
            PassengerType type = passengers.get(p - 1);
            long amount = switch (type) {
                case ADULT -> fare.amount();
                case CHILD -> fare.amount() * fare.childPercent() / 100 / 100 * 100;   // 100원 아래는 버린다
                case HELD_INFANT -> 0;
            };
            items.add(new FareItem(p, segmentNo, fare.fareBasis(), FareItem.Kind.FARE, amount, false));
            for (FareMapper.Surcharge s : surcharges) {
                long extra = switch (type) {
                    case ADULT -> s.adult();
                    case CHILD -> s.child();
                    case HELD_INFANT -> s.infant();
                };
                if (extra > 0) {
                    items.add(new FareItem(p, segmentNo, s.code(), s.kind(), extra, s.refundable()));
                }
            }
        }
        return items;
    }
}
