package study.air.flight;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/** 날마다의 최저가. 검색 진열대에 있는 값으로 그때그때 고르므로 검색과 같은 만큼만 낡는다. */
@Component
public class LowestFares {
    /** total은 어른 한 명의 운임에 세금과 수수료를 더한 값이다. */
    public record Day(LocalDate date, String bookingClass, String brand, long total, int seats) {
    }

    private final Shelf shelf;
    private final OnSale sales;
    private final Clock clock;

    LowestFares(Shelf shelf, OnSale sales, Clock clock) {
        this.shelf = shelf;
        this.sales = sales;
        this.clock = clock;
    }

    /** 살 수 있는 좌석이 없는 날과 등급은 빠진다. 특가에 걸린 좌석도 줄을 서기 전에는 살 수 없으므로 셈하지 않는다. */
    public List<Day> between(String origin, String destination, LocalDate from, LocalDate to) {
        LocalDateTime open = LocalDateTime.now(clock).plus(FlightService.SALES_CLOSE);
        return from.datesUntil(to.plusDays(1)).flatMap(date -> on(date, shelf.flights(origin.toUpperCase(), destination.toUpperCase(), date), open)).toList();
    }

    private Stream<Day> on(LocalDate date, List<Availability.Row> rows, LocalDateTime open) {
        Map<String, Day> cheapest = new HashMap<>();
        for (Availability.Row r : rows) {
            if (r.onSale(open) && r.available() > 0 && sales.find(r.flightId(), r.bookingClass()) == null) {
                cheapest.merge(r.bookingClass(), new Day(date, r.bookingClass(), r.brand(), r.total(), r.available()),
                        (a, b) -> new Day(date, a.bookingClass(), a.brand(), Math.min(a.total(), b.total()), a.seats() + b.seats()));
            }
        }
        return cheapest.values().stream().sorted(Comparator.comparingLong(Day::total));
    }
}
