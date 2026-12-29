package study.air.flight;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.BookingException;

@Service
public class FlightService {
    /** 한 예약에 담을 수 있는 좌석 수. 아마데우스 명세의 numberOfBookableSeats 상한과 같다. */
    public static final int MAX_SEATS = 9;
    /** 출발 한 시간 전에 판매를 닫는다(이 가상 항공사의 규칙). */
    public static final Duration SALES_CLOSE = Duration.ofHours(1);
    /** 탑승 수속은 예정 시각 24시간 전에 열고, 지연까지 셈한 출발 30분 전에 닫는다. */
    public static final Duration CHECK_IN_OPENS = Duration.ofHours(24);
    public static final Duration CHECK_IN_CLOSES = Duration.ofMinutes(30);

    private final FlightMapper flights;
    private final Clock clock;

    public FlightService(FlightMapper flights, Clock clock) {
        this.flights = flights;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Availability> search(String origin, String destination, LocalDate date, int seats) {
        if (seats < 1 || seats > MAX_SEATS) {
            throw BookingException.invalid("SEAT_COUNT", "좌석은 1석부터 9석까지 찾을 수 있습니다.");
        }
        LocalDateTime dayStart = date.atStartOfDay();
        LocalDateTime open = LocalDateTime.now(clock).plus(SALES_CLOSE);
        LocalDateTime from = open.isAfter(dayStart) ? open : dayStart;

        Map<Long, Availability> byFlight = new LinkedHashMap<>();
        for (Availability.Row r : flights.search(origin.toUpperCase(), destination.toUpperCase(), from, dayStart.plusDays(1))) {
            byFlight.computeIfAbsent(r.flightId(), id -> new Availability(id, r.flightNo(), r.origin(), r.destination(),
                            r.departureAt(), r.arrivalAt(), r.delayMinutes(), new ArrayList<>()))
                    .classes().add(new Availability.ClassSeats(r.bookingClass(), r.brand(), r.fare(), r.total(), Math.min(r.available(), MAX_SEATS),
                            r.available() < seats));
        }
        return List.copyOf(byFlight.values());
    }
}
