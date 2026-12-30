package study.air.boarding;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import study.air.cabin.Cabin;
import study.air.cabin.Cabins;
import study.air.common.BookingException;
import study.air.common.FlightLine;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;

/** 손님이 스스로 하는 탑승 수속. 자리를 고르고 탑승권을 받는다. 돈은 움직이지 않는다. */
@Service
public class CheckIn {
    /** 비상구 옆에 앉을 수 있는 나이. */
    public static final int EXIT_ROW_AGE = 15;

    /** 한 사람이 앉을 자리. 자리를 비우면 가장 가까이 모여 앉을 곳으로 정해 준다. */
    public record Wish(@NotNull Integer passengerNo, @Pattern(regexp = "[1-9]\\d?[A-F]") String seatNo) {
    }

    /** 이 편의 좌석표. 누가 앉는지는 알려 주지 않는다. */
    public record SeatMap(Cabin cabin, List<String> taken) {
    }

    public record Pass(int passengerNo, String seatNo, int sequenceNo, String code) {
    }

    private final BoardingMapper boarding;
    private final PnrService pnrs;
    private final PnrMapper pnrRows;
    private final FlightMapper flights;
    private final Cabins cabins;
    private final FlightLine line;
    private final TransactionTemplate tx;
    private final Clock clock;

    CheckIn(BoardingMapper boarding, PnrService pnrs, PnrMapper pnrRows, FlightMapper flights, Cabins cabins, FlightLine line, TransactionTemplate tx, Clock clock) {
        this.boarding = boarding;
        this.pnrs = pnrs;
        this.pnrRows = pnrRows;
        this.flights = flights;
        this.cabins = cabins;
        this.line = line;
        this.tx = tx;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SeatMap seats(String locator, String lastName, int segmentNo) {
        long flightId = segment(pnrs.segments(locator, lastName), segmentNo).flightId();
        return new SeatMap(cabin(flightId), boarding.taken(flightId));
    }

    private Cabin cabin(long flightId) {
        return cabins.of(flights.find(flightId).cabin());
    }

    /** 고른 사람들이 함께 되거나 함께 안 된다. 이미 수속한 사람은 자리만 바뀐다. 안고 타는 유아는 어른을 따라간다. */
    public Pnr checkIn(String locator, String lastName, int segmentNo, List<Wish> wishes, boolean helpsAtExit) {
        return inLine(locator, lastName, segmentNo, (row, segment) -> {
            long flightId = segment.flightId();
            List<Traveller> party = boarding.party(row.id(), flightId);
            Map<Traveller, String> seats = choose(party, wishes, segment, helpsAtExit);

            // 일행끼리 자리를 맞바꾸기도 하므로 모두 일어난 다음에 앉힌다.
            int last = boarding.lastSequence(flightId);
            seats.keySet().forEach(boarding::leave);
            for (Traveller who : seats.keySet()) {
                boarding.sit(flightId, who, seats.get(who), who.sequenceNo() == null ? ++last : who.sequenceNo(), LocalDateTime.now(clock));
            }
            party.stream().filter(p -> seats.containsKey(p) || p.adultNo() != null && seats.keySet().stream().anyMatch(a -> a.passengerNo() == p.adultNo()))
                    .forEach(p -> boarding.mark(p, "CKIN"));
        });
    }

    /** 환불하거나 편을 바꾸려면 먼저 수속을 취소해야 한다. 이미 취소했으면 할 일이 없다. */
    public Pnr undo(String locator, String lastName, int segmentNo) {
        return inLine(locator, lastName, segmentNo, (row, segment) -> {
            requireNotBoarded(boarding.party(row.id(), segment.flightId()));
            forget(row.id(), segment.flightId());
        });
    }

    /**
     * 같은 편의 수속은 항공편 줄을 잠그고 한 번에 하나씩 한다. 그래야 자리와 순번이 겹치지 않고, 결항을 알리는 일과도 엇갈리지 않는다.
     * 먼저 서버 안에서 줄을 서고, 차례가 된 손님만 데이터베이스 연결을 얻는다. 한 편에 수속이 몰려도 다른 손님이 쓸 연결이 남는다.
     */
    private Pnr inLine(String locator, String lastName, int segmentNo, BiConsumer<Pnr.Row, Pnr.Segment> work) {
        long flightId = segment(pnrs.segments(locator, lastName), segmentNo).flightId();
        line.through(List.of(flightId), () -> tx.execute(s -> {
            Pnr.Row row = pnrs.lock(locator, lastName);
            work.accept(row, open(row, segmentNo));
            return null;
        }));
        return pnrs.retrieve(locator, lastName);
    }

    /** 수속한 사람마다 탑승권 한 장. */
    @Transactional(readOnly = true)
    public List<Pass> passes(String locator, String lastName, int segmentNo) {
        Pnr pnr = pnrs.retrieve(locator, lastName);
        Flight flight = flights.find(segment(pnr.segments(), segmentNo).flightId());
        return boarding.party(pnrRows.find(pnr.locator()).id(), flight.id()).stream().filter(p -> p.seatNo() != null)
                .map(p -> new Pass(p.passengerNo(), p.seatNo(), p.sequenceNo(), BoardingPass.of(p, pnr.locator(), flight).code())).toList();
    }

    /** 뜨지 않게 된 편의 수속과 탑승을 없던 일로 한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(long pnrId, long flightId) {
        boarding.reopen(pnrId, flightId);
        boarding.leaveAll(pnrId, flightId);
    }

    /** 지금 수속하거나 취소할 수 있는 구간. 항공편을 잠근 다음에 읽어야 그사이 알린 결항과 지연까지 본다. */
    private Pnr.Segment open(Pnr.Row row, int segmentNo) {
        if (row.status() != Pnr.Status.TICKETED) {
            throw BookingException.conflict("NOT_TICKETED", "항공권이 나온 예약만 탑승 수속을 할 수 있습니다.");
        }
        flights.lock(segment(pnrRows.segments(row.id()), segmentNo).flightId());
        Pnr.Segment segment = segment(pnrRows.segments(row.id()), segmentNo);
        PnrService.requireFlying(List.of(segment));
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(segment.checkInFrom())) {
            throw BookingException.conflict("CHECK_IN_NOT_OPEN", "탑승 수속은 출발 24시간 전에 열립니다.");
        }
        if (now.isAfter(segment.checkInUntil())) {
            throw BookingException.conflict("CHECK_IN_CLOSED", "탑승 수속은 출발 30분 전에 끝났습니다.");
        }
        return segment;
    }

    private static Pnr.Segment segment(List<Pnr.Segment> segments, int segmentNo) {
        return segments.stream().filter(s -> s.segmentNo() == segmentNo).findFirst()
                .orElseThrow(() -> BookingException.invalid("SEGMENT_NOT_FOUND", "그 구간은 이 예약에 없습니다."));
    }

    private Map<Traveller, String> choose(List<Traveller> party, List<Wish> wishes, Pnr.Segment segment, boolean helpsAtExit) {
        requireNotBoarded(party);
        Seating seating = new Seating(cabin(segment.flightId()), new HashSet<>(boarding.taken(segment.flightId())), party,
                segment.departureAt().toLocalDate(), helpsAtExit);
        Map<Traveller, String> seats = new LinkedHashMap<>();
        for (Wish wish : wishes) {
            Traveller who = seating.passenger(wish.passengerNo());
            if (seats.containsKey(who)) {
                throw BookingException.invalid("PASSENGER_TWICE", "한 승객에게 자리를 두 번 적었습니다.");
            }
            String bought = who.boughtSeat();
            if (bought != null && wish.seatNo() != null && !wish.seatNo().equals(bought)) {
                throw BookingException.conflict("SEAT_BOUGHT", "미리 산 " + bought + " 자리가 있어 다른 자리로 바꿀 수 없습니다.");
            }
            seats.put(who, bought != null ? bought : wish.seatNo() == null ? who.seatNo() : wish.seatNo());
            seating.leave(who);
        }
        seats.forEach((who, seatNo) -> {
            // 넓은 자리는 값을 치른 손님의 것이다. 다른 자리가 모자라 이미 거기에 앉은 일행은 그대로 있거나 서로 바꿔도 된다.
            if (seatNo != null && seating.take(who, seatNo).kind() == Cabin.Kind.WIDE && !seatNo.equals(who.boughtSeat())
                    && party.stream().noneMatch(p -> seatNo.equals(p.seatNo()))) {
                throw BookingException.conflict("WIDE_SEAT", "넓은 자리는 미리 산 손님만 앉습니다. 다른 자리를 골라 주세요.");
            }
        });
        List<Traveller> anywhere = seats.keySet().stream().filter(who -> seats.get(who) == null).toList();
        if (!anywhere.isEmpty()) {
            List<String> chosen = seating.anywhere(anywhere.size());
            for (int i = 0; i < chosen.size(); i++) {
                seats.put(anywhere.get(i), chosen.get(i));
            }
        }
        return seats;
    }

    private static void requireNotBoarded(List<Traveller> party) {
        if (party.stream().anyMatch(p -> !p.status().equals("OPEN") && !p.status().equals("CKIN"))) {
            throw BookingException.conflict("ALREADY_BOARDED", "이미 탑승한 구간입니다.");
        }
    }
}
