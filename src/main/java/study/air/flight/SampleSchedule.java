package study.air.flight;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import study.air.cabin.Cabins;

/** 앱을 켤 때 앞으로 30일 치 가상 시간표를 채운다. 이미 있는 편은 건너뛴다. */
@Component
@Order(0)
@ConditionalOnBooleanProperty("air.seed")
class SampleSchedule implements ApplicationRunner {
    /** fare는 평일 낮의 일반 운임이고, cabin은 비행기의 좌석 배치다. */
    private record Route(String no, String from, String to, String time, int minutes, long fare, String cabin) {
    }

    private static final List<Route> ROUTES = List.of(
            new Route("ZX101", "GMP", "CJU", "07:10", 70, 89000, "738-189"), new Route("ZX102", "CJU", "GMP", "09:05", 70, 89000, "738-189"),
            new Route("ZX105", "GMP", "CJU", "12:30", 70, 89000, "738-174"), new Route("ZX106", "CJU", "GMP", "14:20", 70, 89000, "738-174"),
            new Route("ZX109", "GMP", "CJU", "18:40", 70, 89000, "32Q-194"), new Route("ZX110", "CJU", "GMP", "20:30", 70, 89000, "32Q-194"),
            new Route("ZX301", "PUS", "CJU", "10:00", 55, 71000, "AT7-70"), new Route("ZX302", "CJU", "PUS", "16:10", 55, 71000, "AT7-70"));

    private final FlightMapper flights;
    private final Cabins cabins;
    private final Clock clock;

    SampleSchedule(FlightMapper flights, Cabins cabins, Clock clock) {
        this.flights = flights;
        this.cabins = cabins;
        this.clock = clock;
    }

    /** 금요일과 주말은 비싸고, 이른 아침과 늦은 저녁은 싸다. */
    private static int percent(LocalDateTime departure) {
        int week = switch (departure.getDayOfWeek()) {
            case FRIDAY, SUNDAY -> 125;
            case SATURDAY -> 115;
            default -> 100;
        };
        return departure.getHour() < 8 || departure.getHour() >= 20 ? week - 12 : week;
    }

    /** 느린 컴퓨터에서 처음 켤 때는 다른 일보다 오래 걸릴 수 있다. */
    @Override
    @Transactional(timeout = 300)
    public void run(ApplicationArguments args) {
        LocalDate today = LocalDate.now(clock);
        for (int day = 0; day < 30; day++) {
            for (Route r : ROUTES) {
                LocalDateTime departure = today.plusDays(day).atTime(LocalTime.parse(r.time()));
                if (add(r, departure)) {
                    long id = flights.findId(r.no(), departure);
                    long fare = r.fare() * percent(departure) / 100;
                    int seats = cabins.of(r.cabin()).capacity(), sale = 4, saver = (seats - sale) / 3;
                    flights.addInventory(id, "Y", seats - saver - sale, fare / 100 * 100);
                    flights.addInventory(id, "M", saver, fare * 7 / 10 / 100 * 100);
                    flights.addInventory(id, "K", sale, fare / 3 / 100 * 100);
                }
            }
        }
    }

    /** 함께 켜진 다른 서버가 같은 편을 넣고 있으면 그쪽이 끝나기를 기다렸다가 건너뛴다. */
    private boolean add(Route r, LocalDateTime departure) {
        try {
            return flights.addFlight(r.no(), r.from(), r.to(), departure, departure.plusMinutes(r.minutes()), r.cabin()) == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }
}
