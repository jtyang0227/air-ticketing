package study.air.boarding;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.flight.FlightMapper;
import study.air.pnr.Pnr;

/** 탑승 수속이 열리기 전에 미리 파는 자리. 값은 모두 연습용이다. */
@Component
public class SeatSale {
    /** 앞에서 이만큼의 줄은 먼저 내리는 자리라 값이 다르다. */
    public static final int FRONT_ROWS = 3;
    public static final long FRONT = 7_000;
    public static final long EXIT = 10_000;
    public static final long OTHER = 3_000;

    private final BoardingMapper boarding;
    private final FlightMapper flights;

    SeatSale(BoardingMapper boarding, FlightMapper flights) {
        this.boarding = boarding;
        this.flights = flights;
    }

    /** 승객 번호마다 고른 자리를 팔 수 있는지 보고, 승객 번호마다의 값을 준다. 항공편 줄을 잠그고 보므로 같은 자리를 두 손님에게 팔지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Integer, Long> price(long pnrId, Pnr.Segment segment, Map<Integer, String> seats, boolean helpsAtExit) {
        flights.lock(segment.flightId());
        List<Traveller> party = boarding.party(pnrId, segment.flightId());
        Cabin cabin = new Cabin(boarding.capacity(segment.flightId()));
        Seating seating = new Seating(cabin, new HashSet<>(boarding.taken(segment.flightId())), party, segment.departureAt().toLocalDate(), helpsAtExit);
        Map<Integer, Long> prices = new HashMap<>();
        seats.forEach((passengerNo, seatNo) -> {
            Traveller who = seating.passenger(passengerNo);
            if (who.boughtSeat() != null) {
                throw BookingException.conflict("SEAT_BOUGHT", who.boughtSeat() + " 자리를 이미 사셨습니다. 바꾸시려면 산 자리를 먼저 취소해 주세요.");
            }
            seating.take(who, seatNo);
            prices.put(passengerNo, cabin.exit(seatNo) ? EXIT : Cabin.row(seatNo) <= FRONT_ROWS ? FRONT : OTHER);
        });
        return prices;
    }
}
