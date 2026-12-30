package study.air.flight;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import study.air.common.Shared;

/**
 * 검색 진열대. 앞으로 떠날 편의 좌석과 값을 서버가 들고 있다가, 찾는 손님이 있으면 1초에 한 번 그동안 바뀐 것만 데이터베이스에서 읽는다.
 * 몇 명이 찾든, 어느 날을 찾든 데이터베이스가 하는 일은 같다. 예약은 여기를 보지 않고 데이터베이스에서 좌석과 값을 다시 확인한다.
 */
@Component
public class Shelf {
    private static final Comparator<Availability.Row> ORDER = Comparator.comparing(Availability.Row::departureAt)
            .thenComparing(Availability.Row::flightId).thenComparing(Availability.Row::fare, Comparator.reverseOrder());

    private record Place(String origin, String destination, LocalDate date) {
        static Place of(Availability.Row r) {
            return new Place(r.origin(), r.destination(), r.departureAt().toLocalDate());
        }
    }

    /** scn은 "이 번호로 커밋한 것까지는 모두 보았다"는 표시다. */
    private record Goods(Map<Place, List<Availability.Row>> flights, long scn) {
    }

    private final FlightMapper mapper;
    private final Clock clock;
    private final Shared<Goods> goods;

    Shelf(FlightMapper mapper, Clock clock, @Value("${air.search.fresh}") Duration fresh) {
        this.mapper = mapper;
        this.clock = clock;
        this.goods = new Shared<>(fresh, this::put);
    }

    /**
     * 그날 그 노선에 뜨는 모든 편. 결항했거나 이미 떠난 편도 들어 있다.
     * 부르는 쪽의 트랜잭션 안에서 읽으면 아직 커밋하지 않은 좌석 수가 모든 손님에게 보이므로, 언제나 그 밖에서 읽는다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    List<Availability.Row> flights(String origin, String destination, LocalDate date) {
        return goods.get().flights().getOrDefault(new Place(origin, destination, date), List.of());
    }

    /** 그날 뜨는 모든 노선의 편. 등급마다가 아니라 편마다 한 줄이다. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    List<Availability.Row> day(LocalDate date) {
        Map<Long, Availability.Row> byFlight = new HashMap<>();
        goods.get().flights().forEach((place, rows) -> {
            if (place.date().equals(date)) {
                rows.forEach(r -> byFlight.putIfAbsent(r.flightId(), r));
            }
        });
        return byFlight.values().stream().sorted(ORDER).toList();
    }

    /** 오늘부터 뜨는 모든 편. 등급마다 한 줄이다. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    Stream<Availability.Row> all() {
        return goods.get().flights().values().stream().flatMap(List::stream);
    }

    /** 처음부터 다시 채운다. 지나간 날을 치우고, 누군가 표에서 직접 지운 줄처럼 바뀐 번호로는 알 수 없는 것까지 맞춘다. */
    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    public void refill() {
        goods.renew();
    }

    private Goods put(Goods before) {
        Map<Place, List<Availability.Row>> flights = before == null ? new HashMap<>() : new HashMap<>(before.flights());
        long scn = before == null ? 0 : before.scn();
        Set<Place> touched = new HashSet<>();
        for (Availability.Row row : mapper.changed(scn, LocalDate.now(clock).atStartOfDay())) {
            Place place = Place.of(row);
            if (touched.add(place)) {
                flights.put(place, new ArrayList<>(flights.getOrDefault(place, List.of())));   // 다른 손님이 보고 있는 목록은 건드리지 않는다
            }
            List<Availability.Row> rows = flights.get(place);
            rows.removeIf(r -> r.flightId() == row.flightId() && r.bookingClass().equals(row.bookingClass()));
            rows.add(row);
            scn = Math.max(scn, row.scn());
        }
        touched.forEach(place -> flights.get(place).sort(ORDER));
        return new Goods(flights, scn);
    }
}
