package study.air.ticket;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import study.air.boarding.SeatSale;
import study.air.common.BookingException;
import study.air.fare.FareItem;
import study.air.fare.Fares;
import study.air.payment.Payment;
import study.air.payment.Refunds;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;

/**
 * 부가서비스. 항공권이 나온 예약에 위탁 수하물과 자리를 더 판다.
 * 산 값은 항공권에 저장된 값에 한 줄로 더한다. 그래서 무효와 환불, 매출이 운임과 같은 길로 흐르고, 어긋나면 같은 검사에 걸린다.
 * 모두 예약을 잠근 트랜잭션 안에서 부른다.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class Extras {
    /** 누구나 기내에 가지고 타는 짐. 팔지 않으므로 안내에만 쓴다. */
    public static final int CABIN_BAG = 10;
    /** 위탁 수하물은 이만큼씩 더 산다. 무게와 값은 모두 연습용이다. */
    public static final int BAG_STEP = 5;
    /** 한 승객이 한 구간에 더 살 수 있는 무게. */
    public static final int BAG_MOST = 20;
    public static final long BAG_STEP_PRICE = 8_000;

    /** 한 승객이 한 구간에 고른 것. 수하물과 자리 가운데 하나만 적어도 된다. */
    public record Wish(@NotNull Integer passengerNo, @NotNull Integer segmentNo, Integer bagKg, @Pattern(regexp = "[1-9]\\d?[A-F]") String seatNo) {
    }

    /** 값을 매긴 한 건. 결제가 끝나면 문서 한 장이 된다. */
    record Item(int passengerNo, int segmentNo, String kind, Integer kg, Long flightId, String seatNo, long amount) {
    }

    private record Place(int passengerNo, int segmentNo) {
    }

    private final ExtraMapper extras;
    private final TicketMapper tickets;
    private final PnrMapper pnrRows;
    private final SeatSale seats;
    private final Fares fares;
    private final Refunds refunds;

    Extras(ExtraMapper extras, TicketMapper tickets, PnrMapper pnrRows, SeatSale seats, Fares fares, Refunds refunds) {
        this.extras = extras;
        this.tickets = tickets;
        this.pnrRows = pnrRows;
        this.seats = seats;
        this.fares = fares;
        this.refunds = refunds;
    }

    /** 고른 것을 모두 팔 수 있는지 보고 값을 매긴다. 하나라도 안 되면 모두 팔지 않는다. */
    List<Item> price(Pnr.Row row, List<Wish> wishes, boolean helpsAtExit, LocalDateTime now) {
        List<Pnr.Segment> segments = pnrRows.segments(row.id());
        Set<Integer> seated = pnrRows.passengers(row.id()).stream().filter(p -> p.type().seated()).map(Pnr.Passenger::passengerNo).collect(Collectors.toSet());
        Map<Place, Integer> bought = pnrRows.extras(row.id()).stream().filter(e -> e.kg() != null)
                .collect(Collectors.groupingBy(e -> new Place(e.passengerNo(), e.segmentNo()), Collectors.summingInt(Pnr.Extra::kg)));
        Set<Place> seen = new HashSet<>();
        List<Item> items = new ArrayList<>();
        // 편을 잠그는 순서가 손님마다 다르면 서로를 기다리게 되므로, 누구나 앞 구간부터 본다.
        wishes.stream().collect(Collectors.groupingBy(Wish::segmentNo, TreeMap::new, Collectors.toList())).forEach((segmentNo, chosen) -> {
            Pnr.Segment segment = segment(segments, segmentNo);
            PnrService.requireFlying(List.of(segment));
            requireEarly(segment, now);
            Map<Integer, String> wanted = new LinkedHashMap<>();
            for (Wish wish : chosen) {
                Place place = new Place(wish.passengerNo(), segmentNo);
                if (!seated.contains(wish.passengerNo())) {
                    throw BookingException.invalid("PASSENGER_NOT_FOUND", "자리에 앉는 승객에게만 수하물과 자리를 더할 수 있습니다.");
                }
                if (!seen.add(place)) {
                    throw BookingException.invalid("PASSENGER_TWICE", "한 승객의 같은 구간을 두 번 적었습니다.");
                }
                if (wish.bagKg() == null && wish.seatNo() == null) {
                    throw BookingException.invalid("EXTRA_EMPTY", "더할 수하물이나 자리를 골라 주세요.");
                }
                if (wish.bagKg() != null) {
                    items.add(bag(wish, bought.getOrDefault(place, 0)));
                }
                if (wish.seatNo() != null) {
                    wanted.put(wish.passengerNo(), wish.seatNo());
                }
            }
            if (!wanted.isEmpty()) {
                Map<Integer, Long> prices = seats.price(row.id(), segment, wanted, helpsAtExit);
                wanted.forEach((passengerNo, seatNo) ->
                        items.add(new Item(passengerNo, segmentNo, "SEAT", null, segment.flightId(), seatNo, prices.get(passengerNo))));
            }
        });
        return items;
    }

    /** 결제하는 동안 문서를 만들어 잡아 둔다. */
    void hold(Pnr.Row row, List<Item> items, long paymentId) {
        items.forEach(item -> extras.hold(row.id(), item, paymentId));
    }

    void issue(Pnr.Row row, Payment paid, LocalDateTime now) {
        TicketDesk.requirePaying(row);
        List<Pnr.Segment> segments = pnrRows.segments(row.id());
        List<Integer> held = extras.heldSegments(row.id(), paid.id());
        // 결제한 답을 하루 넘게 듣지 못한 사이에 떠났으면 쓸 수 없는 것을 판 셈이고, 이미 매출로 넘긴 구간의 값까지 바뀐다.
        if (held.isEmpty() || held.stream().anyMatch(no -> !now.isBefore(segment(segments, no).leavesAt()))) {
            throw new IllegalStateException(row.locator() + ": 이미 떠난 편이라 부가서비스를 낼 수 없습니다.");
        }
        extras.issue(row.id(), paid.id(), now);
        restate(row, now);
        tickets.sell(row.id(), "EXTRA", paid.amount(), now);
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETED);
    }

    void abandon(Pnr.Row row, Payment refused) {
        extras.fail(row.id(), refused.id());
        pnrRows.setStatus(row.id(), Pnr.Status.TICKETED);
    }

    /** 산 것 하나만 취소하고 낸 값을 모두 돌려준다. 이미 돌려준 것이면 할 일이 없다. */
    List<Payment> giveBack(Pnr.Row row, String docNo, LocalDateTime now) {
        ExtraMapper.Row one = extras.find(row.id(), docNo);
        if (one != null && one.status().equals("RETURNED")) {
            return List.of();
        }
        if (one == null || !one.status().equals("ISSUED")) {
            throw BookingException.notFound("EXTRA_NOT_FOUND", "그 번호의 부가서비스가 이 예약에 없습니다.");
        }
        Pnr.Segment segment = segment(pnrRows.segments(row.id()), one.segmentNo());
        if (!segment.cancelled()) {
            requireEarly(segment, now);
        }
        extras.giveBack(docNo, now);
        restate(row, now);
        tickets.sell(row.id(), "EXTRA", -one.amount(), now);
        return refunds.request(row.id(), Payment.Purpose.EXTRA, one.amount());
    }

    private static Item bag(Wish wish, int bought) {
        int kg = wish.bagKg();
        if (kg <= 0 || kg % BAG_STEP != 0 || bought + kg > BAG_MOST) {
            throw BookingException.invalid("BAG_KG", "위탁 수하물은 한 분이 한 구간에 " + BAG_STEP + "kg씩 모두 " + BAG_MOST + "kg까지 더할 수 있습니다."
                    + (bought > 0 ? " 이미 " + bought + "kg을 더하셨습니다." : ""));
        }
        return new Item(wish.passengerNo(), wish.segmentNo(), "BAG", kg, null, null, kg / BAG_STEP * BAG_STEP_PRICE);
    }

    /** 탑승 수속이 열리면 자리를 그냥 고를 수 있으므로, 그 전까지만 사고 취소한다. */
    private static void requireEarly(Pnr.Segment segment, LocalDateTime now) {
        if (!now.isBefore(segment.checkInFrom())) {
            throw BookingException.conflict("EXTRA_CLOSED", "추가 수하물과 사전 좌석은 출발 24시간 전까지만 사거나 취소할 수 있습니다.");
        }
    }

    private static Pnr.Segment segment(List<Pnr.Segment> segments, int segmentNo) {
        return segments.stream().filter(s -> s.segmentNo() == segmentNo).findFirst()
                .orElseThrow(() -> BookingException.invalid("SEGMENT_NOT_FOUND", "그 구간은 이 예약에 없습니다."));
    }

    /** 부가서비스 줄을 지금 가지고 있는 것으로 다시 써서 새 값으로 저장하고, 쓰고 있는 항공권이 그것을 가리키게 한다. */
    private void restate(Pnr.Row row, LocalDateTime now) {
        List<FareItem> items = new ArrayList<>(fares.stored(row.id()).items().stream().filter(i -> !i.extra()).toList());
        items.addAll(extras.lines(row.id()));
        tickets.restate(row.id(), fares.store(row.id(), items, now));
    }
}
