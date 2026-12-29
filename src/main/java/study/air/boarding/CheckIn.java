package study.air.boarding;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import study.air.common.BookingException;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;
import study.air.pnr.PnrService;

/** 손님이 스스로 하는 탑승 수속. 자리를 고르고 탑승권을 받는다. 돈은 움직이지 않는다. */
@Service
public class CheckIn {
    /** 한 사람이 앉을 자리. 자리를 비우면 가장 가까이 모여 앉을 곳으로 정해 준다. */
    public record Wish(@NotNull Integer passengerNo, @Pattern(regexp = "[1-9]\\d?[A-F]") String seatNo) {
    }

    /** 이 편의 좌석표. 누가 앉는지는 알려 주지 않는다. */
    public record SeatMap(int capacity, int exitRow, List<String> taken) {
    }

    public record Pass(int passengerNo, String seatNo, int sequenceNo, String code) {
    }

    /** 한 편에서 함께 데이터베이스로 가는 손님 수. 한 명이 잠그고 앉는 동안 한 명은 바로 이어받으려고 기다린다. */
    private static final int AT_ONCE = 2;

    private final BoardingMapper boarding;
    private final PnrService pnrs;
    private final PnrMapper pnrRows;
    private final FlightMapper flights;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final List<Semaphore> lines = Stream.generate(() -> new Semaphore(AT_ONCE)).limit(64).toList();

    CheckIn(BoardingMapper boarding, PnrService pnrs, PnrMapper pnrRows, FlightMapper flights, TransactionTemplate tx, Clock clock) {
        this.boarding = boarding;
        this.pnrs = pnrs;
        this.pnrRows = pnrRows;
        this.flights = flights;
        this.tx = tx;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SeatMap seats(String locator, String lastName, int segmentNo) {
        long flightId = segment(pnrs.segments(locator, lastName), segmentNo).flightId();
        int capacity = boarding.capacity(flightId);
        return new SeatMap(capacity, new Cabin(capacity).exitRow(), boarding.taken(flightId));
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
     * 그런데 기다리는 손님마다 데이터베이스 연결을 하나씩 쥐고 있으면 연결이 바닥나 검색하는 손님까지 느려진다.
     * 그래서 먼저 서버 안에서 줄을 서고, 차례가 된 손님만 연결을 얻는다. 여러 서버가 함께 팔아도 자리는 데이터베이스의 잠금이 지킨다.
     */
    private Pnr inLine(String locator, String lastName, int segmentNo, BiConsumer<Pnr.Row, Pnr.Segment> work) {
        long flightId = segment(pnrs.segments(locator, lastName), segmentNo).flightId();
        Semaphore line = lines.get((int) (flightId % lines.size()));
        line.acquireUninterruptibly();
        try {
            tx.executeWithoutResult(s -> {
                Pnr.Row row = pnrs.lock(locator, lastName);
                work.accept(row, open(row, segmentNo));
            });
        } finally {
            line.release();
        }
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
        Cabin cabin = new Cabin(boarding.capacity(segment.flightId()));
        Set<String> taken = new HashSet<>(boarding.taken(segment.flightId()));
        Map<Traveller, String> seats = new LinkedHashMap<>();
        for (Wish wish : wishes) {
            Traveller who = party.stream().filter(p -> p.passengerNo() == wish.passengerNo() && p.adultNo() == null).findFirst()
                    .orElseThrow(() -> BookingException.invalid("PASSENGER_NOT_FOUND", "자리에 앉을 승객이 아닙니다."));
            if (seats.containsKey(who)) {
                throw BookingException.invalid("PASSENGER_TWICE", "한 승객에게 자리를 두 번 적었습니다.");
            }
            seats.put(who, wish.seatNo() == null ? who.seatNo() : wish.seatNo());
            taken.remove(who.seatNo());
        }
        List<Traveller> anywhere = new ArrayList<>();
        seats.forEach((who, seatNo) -> {
            if (seatNo == null) {
                anywhere.add(who);
                return;
            }
            if (!cabin.seats().contains(seatNo)) {
                throw BookingException.invalid("NO_SUCH_SEAT", seatNo + "는 이 비행기에 없는 자리입니다.");
            }
            if (!taken.add(seatNo)) {
                throw BookingException.conflict("SEAT_TAKEN", seatNo + "는 방금 다른 손님이 골랐습니다. 다른 자리를 골라 주세요.");
            }
            if (cabin.exit(seatNo)) {
                requireHelper(who, party, segment, helpsAtExit);
            }
        });
        if (!anywhere.isEmpty()) {
            List<String> chosen = Cabin.together(cabin.seats().stream().filter(s -> !taken.contains(s) && !cabin.exit(s)).toList(), anywhere.size());
            for (int i = 0; i < chosen.size(); i++) {
                seats.put(anywhere.get(i), chosen.get(i));
            }
        }
        return seats;
    }

    private static void requireHelper(Traveller who, List<Traveller> party, Pnr.Segment segment, boolean helps) {
        boolean holdsInfant = party.stream().anyMatch(p -> p.adultNo() != null && p.adultNo() == who.passengerNo());
        if (!who.fitForExit(holdsInfant, segment.departureAt().toLocalDate())) {
            throw BookingException.conflict("EXIT_ROW", "비상구 옆자리에는 유아를 안지 않은 15세 이상만 앉을 수 있습니다.");
        }
        if (!helps) {
            throw BookingException.invalid("EXIT_ROW_CONSENT", "비상구 옆자리에 앉으려면 비상시에 승무원을 돕겠다고 확인해 주셔야 합니다.");
        }
    }

    private static void requireNotBoarded(List<Traveller> party) {
        if (party.stream().anyMatch(p -> !p.status().equals("OPEN") && !p.status().equals("CKIN"))) {
            throw BookingException.conflict("ALREADY_BOARDED", "이미 탑승한 구간입니다.");
        }
    }
}
