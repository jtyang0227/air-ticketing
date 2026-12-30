package study.air.disruption;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;
import study.air.disruption.Disruption.Kind;
import study.air.disruption.Disruption.Reason;
import study.air.flight.Flight;
import study.air.flight.FlightMapper;

/** 직원이 결항과 지연을 알리는 곳. 여기서는 판매만 닫고, 손님의 예약은 Rebooking이 하나씩 처리한다. */
@Service
public class Disruptions {
    private final DisruptionMapper disruptions;
    private final FlightMapper flights;
    private final Clock clock;

    Disruptions(DisruptionMapper disruptions, FlightMapper flights, Clock clock) {
        this.disruptions = disruptions;
        this.flights = flights;
        this.clock = clock;
    }

    @Transactional
    public void cancel(long flightId, Reason reason) {
        LocalDateTime now = LocalDateTime.now(clock);
        Flight flight = notDeparted(flightId, now);
        flights.cancel(flightId, now);
        flights.closeSales(flightId);
        disruptions.add(flightId, Kind.CANCEL, reason, flight.delayMinutes(), now);
    }

    /** minutes는 예정 시각보다 늦어지는 시간이다. 다시 제시간에 뜨게 됐으면 0을 준다. */
    @Transactional
    public void delay(long flightId, int minutes, Reason reason) {
        LocalDateTime now = LocalDateTime.now(clock);
        Flight flight = notDeparted(flightId, now);
        if (flight.delayMinutes() == minutes) {
            throw BookingException.conflict("SAME_DELAY", "지금 알린 시각과 같습니다.");
        }
        // 늦춘 시각을 당기다가 지난 시각을 적으면, 아직 뜨지 않은 편이 이미 떠난 편이 되고 닫은 날의 매출에도 끼어든다.
        if (!flight.departureAt().plusMinutes(minutes).isAfter(now)) {
            throw BookingException.conflict("PAST_DEPARTURE", "이미 지난 시각으로는 바꿀 수 없습니다. 지금보다 뒤에 떠나게 적어야 합니다.");
        }
        flights.delay(flightId, minutes);
        disruptions.add(flightId, Kind.DELAY, reason, minutes, now);
    }

    @Transactional(readOnly = true)
    public Operations on(LocalDate date) {
        LocalDateTime from = date.atStartOfDay();
        return new Operations(disruptions.day(from, from.plusDays(1)), disruptions.choosing(from, from.plusDays(1)).stream().map(Operations.Choosing::masked).toList());
    }

    private Flight notDeparted(long flightId, LocalDateTime now) {
        Flight flight = flights.lock(flightId);
        if (flight == null) {
            throw BookingException.notFound("FLIGHT_NOT_FOUND", "항공편을 찾을 수 없습니다.");
        }
        if (flight.cancelled()) {
            throw BookingException.conflict("ALREADY_CANCELLED", "이미 결항한 편입니다. 다시 띄우려면 새 편을 만들어야 합니다.");
        }
        if (!now.isBefore(flight.leavesAt())) {
            throw BookingException.conflict("DEPARTED", "이미 떠난 편입니다.");
        }
        return flight;
    }
}
