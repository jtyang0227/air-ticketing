package study.air.flight;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import study.air.cabin.Cabin;
import study.air.cabin.Cabins;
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

    private final Shelf shelf;
    private final OnSale sales;
    private final Cabins cabins;
    private final Clock clock;

    FlightService(Shelf shelf, OnSale sales, Cabins cabins, Clock clock) {
        this.shelf = shelf;
        this.sales = sales;
        this.cabins = cabins;
        this.clock = clock;
    }

    public List<Availability> search(String origin, String destination, LocalDate date, int seats) {
        if (seats < 1 || seats > MAX_SEATS) {
            throw BookingException.invalid("SEAT_COUNT", "좌석은 1석부터 9석까지 찾을 수 있습니다.");
        }
        LocalDateTime open = LocalDateTime.now(clock).plus(SALES_CLOSE);
        Map<Long, Availability> byFlight = new LinkedHashMap<>();
        for (Availability.Row r : shelf.flights(origin.toUpperCase(), destination.toUpperCase(), date)) {
            if (!r.onSale(open)) {
                continue;
            }
            byFlight.computeIfAbsent(r.flightId(), id -> new Availability(id, r.flightNo(), r.origin(), r.destination(),
                            r.departureAt(), r.arrivalAt(), r.delayMinutes(), aircraft(r), new ArrayList<>()))
                    .classes().add(new Availability.ClassSeats(r.bookingClass(), r.brand(), r.fare(), r.total(), Math.min(r.available(), MAX_SEATS),
                            r.available() < seats, sales.find(r.flightId(), r.bookingClass())));
        }
        return List.copyOf(byFlight.values());
    }

    /** 그날의 모든 편이 지금 어떤지. 오늘부터 앞으로의 날만 있다. */
    public List<FlightStatus> status(LocalDate date) {
        LocalDateTime now = LocalDateTime.now(clock);
        return shelf.day(date).stream().map(r -> FlightStatus.of(r, aircraft(r), now)).toList();
    }

    private String aircraft(Availability.Row row) {
        return cabins.of(row.cabin()).aircraft();
    }

    /** 비행기 한 대와 그 비행기로 뜨는 편들. */
    public record Plane(Cabin cabin, Set<String> flightNos) {
    }

    /** 오늘부터 뜨는 비행기들. 좌석이 많은 것부터. */
    public List<Plane> planes() {
        Map<String, Set<String>> byCabin = shelf.all().collect(Collectors.groupingBy(Availability.Row::cabin,
                Collectors.mapping(Availability.Row::flightNo, Collectors.toCollection(TreeSet::new))));
        return byCabin.entrySet().stream().map(e -> new Plane(cabins.of(e.getKey()), e.getValue()))
                .sorted(Comparator.comparingInt((Plane p) -> p.cabin().capacity()).reversed()).toList();
    }
}
