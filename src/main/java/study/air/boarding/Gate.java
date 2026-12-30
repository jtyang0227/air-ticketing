package study.air.boarding;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.cabin.Cabin;
import study.air.cabin.Cabins;
import study.air.common.BookingException;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;
import study.air.pnr.Pnr;
import study.air.pnr.PnrMapper;

/** 탑승구. 탑승권을 읽어 태우고, 비행기가 떠나면 탄 구간과 타지 않은 구간을 마무리한다. */
@Service
public class Gate {
    /** 수속한 손님 한 명. infants는 안고 타는 유아의 수이고, 아직 타지 않았으면 boardedAt이 비어 있다. */
    public record Seat(String seatNo, int sequenceNo, String name, int infants, LocalDateTime boardedAt) {
    }

    /** ticketed는 이 편의 항공권을 가진 손님이다. 유아는 세지 않는다. */
    public record View(Flight flight, Cabin cabin, int ticketed, List<Seat> seats) {
    }

    private static final Logger log = LoggerFactory.getLogger(Gate.class);

    private final BoardingMapper boarding;
    private final FlightMapper flights;
    private final PnrMapper pnrs;
    private final Cabins cabins;
    private final TransactionTemplate tx;
    private final Clock clock;

    Gate(BoardingMapper boarding, FlightMapper flights, PnrMapper pnrs, Cabins cabins, TransactionTemplate tx, Clock clock) {
        this.boarding = boarding;
        this.flights = flights;
        this.pnrs = pnrs;
        this.cabins = cabins;
        this.tx = tx;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public View view(long flightId) {
        Flight flight = found(flights.find(flightId));
        return new View(flight, cabins.of(flight.cabin()), boarding.ticketed(flightId), boarding.seats(flightId));
    }

    /** 탑승권 하나를 찍고 앉을 자리를 돌려준다. 안고 타는 유아도 함께 탄 것으로 적는다. 같은 탑승권을 두 곳에서 동시에 찍어도 한 번만 탄다. */
    @Transactional
    public Seat board(long flightId, String code) {
        BoardingPass pass = BoardingPass.read(code);
        Pnr.Row row = pnrs.findForUpdate(pass.locator());
        Flight flight = found(flights.lock(flightId));   // 결항을 알리는 일, 떠난 편을 마무리하는 일과 엇갈리지 않게
        if (!pass.isFor(flight)) {
            throw BookingException.conflict("WRONG_FLIGHT", "이 비행기의 탑승권이 아닙니다. %s%s편 탑승권입니다."
                    .formatted(pass.flightNo().equals(flight.flightNo()) ? "다른 날의 " : "", pass.flightNo()));
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (flight.cancelled() || !now.isBefore(flight.leavesAt())) {
            throw BookingException.conflict("GATE_CLOSED", flight.cancelled() ? "결항한 편입니다." : "이미 떠난 편입니다.");
        }
        List<Traveller> party = row == null ? List.of() : boarding.party(row.id(), flightId);
        Traveller who = party.stream().filter(p -> pass.seatNo().equals(p.seatNo()) && pass.sequenceNo() == p.sequenceNo()).findFirst()
                .orElseThrow(() -> BookingException.conflict("OLD_PASS", "자리를 바꿨거나 수속을 취소해 쓸 수 없는 탑승권입니다. 새 탑승권을 열어 보여 주셔야 합니다."));
        if (who.boardedAt() != null) {
            throw BookingException.conflict("ALREADY_BOARDED", who.seatNo() + " 손님은 이미 탔습니다.");
        }
        List<Traveller> infants = party.stream().filter(p -> p.adultNo() != null && p.adultNo() == who.passengerNo()).toList();
        boarding.mark(who, "LFTD");
        infants.forEach(i -> boarding.mark(i, "LFTD"));
        boarding.boarded(who, now);
        return new Seat(who.seatNo(), who.sequenceNo(), who.lastName() + " " + who.firstName(), infants.size(), now);
    }

    /** 떠난 편을 찾아 마무리한다. 할 일을 따로 적어 두지 않으므로, 서버가 꺼졌다 켜져도 남은 편부터 이어진다. */
    @Scheduled(fixedDelay = 30_000)
    public void closeDeparted() {
        for (long flightId : boarding.departed(LocalDateTime.now(clock))) {
            try {
                tx.executeWithoutResult(s -> close(flightId));
            } catch (RuntimeException e) {
                log.error("떠난 편 {}을 마무리하지 못했습니다. 다음 차례에 다시 합니다.", flightId, e);
            }
        }
    }

    /** 이 시각까지 떠났는데 아직 마무리하지 못한 편이 있는지. 있으면 누가 탔는지 다 모르므로 그날의 매출을 셀 수 없다. */
    @Transactional(readOnly = true)
    public boolean unfinished(LocalDateTime by) {
        return !boarding.departed(by).isEmpty();
    }

    /** 탄 구간은 탑승으로 끝내고, 수속만 하고 타지 않은 손님은 항공권을 다시 타기 전으로 돌려놓아 규정대로 환불받을 수 있게 한다. */
    private void close(long flightId) {
        Flight flight = flights.lock(flightId);
        if (LocalDateTime.now(clock).isBefore(flight.leavesAt())) {
            return;   // 찾은 다음에 지연을 알렸다
        }
        boarding.flown(flightId);
        boarding.noShow(flightId);
        boarding.leaveNoShow(flightId);
        boarding.close(flightId);
    }

    private static Flight found(Flight flight) {
        if (flight == null) {
            throw BookingException.notFound("FLIGHT_NOT_FOUND", "항공편을 찾을 수 없습니다.");
        }
        return flight;
    }
}
