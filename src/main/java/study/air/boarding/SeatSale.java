package study.air.boarding;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.cabin.Cabin;
import study.air.cabin.Cabins;
import study.air.common.BookingException;
import study.air.flight.FlightMapper;
import study.air.pnr.Pnr;

/** 탑승 수속이 열리기 전에 미리 파는 자리. */
@Component
public class SeatSale {
    /** 자리의 종류마다의 값. 모두 연습용이다. */
    public static final Map<Cabin.Kind, Long> PRICES = Collections.unmodifiableMap(new EnumMap<>(Map.of(
            Cabin.Kind.WIDE, 30_000L, Cabin.Kind.NEAR_DOOR, 7_000L, Cabin.Kind.EXIT, 10_000L, Cabin.Kind.PLAIN, 3_000L)));

    private final BoardingMapper boarding;
    private final FlightMapper flights;
    private final Cabins cabins;

    SeatSale(BoardingMapper boarding, FlightMapper flights, Cabins cabins) {
        this.boarding = boarding;
        this.flights = flights;
        this.cabins = cabins;
    }

    /** 승객 번호마다 고른 자리를 팔 수 있는지 보고, 승객 번호마다의 값을 준다. 항공편 줄을 잠그고 보므로 같은 자리를 두 손님에게 팔지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Integer, Long> price(long pnrId, Pnr.Segment segment, Map<Integer, String> seats, boolean helpsAtExit) {
        Cabin cabin = cabins.of(flights.lock(segment.flightId()).cabin());
        List<Traveller> party = boarding.party(pnrId, segment.flightId());
        Seating seating = new Seating(cabin, new HashSet<>(boarding.taken(segment.flightId())), party, segment.departureAt().toLocalDate(), helpsAtExit);
        Map<Integer, Long> prices = new HashMap<>();
        seats.forEach((passengerNo, seatNo) -> {
            Traveller who = seating.passenger(passengerNo);
            if (who.boughtSeat() != null) {
                throw BookingException.conflict("SEAT_BOUGHT", who.boughtSeat() + " 자리를 이미 사셨습니다. 바꾸시려면 산 자리를 먼저 취소해 주세요.");
            }
            prices.put(passengerNo, PRICES.get(seating.take(who, seatNo).kind()));
        });
        return prices;
    }
}
