package study.air.flight;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 날마다의 최저가. 요약 표(lowest_fare)에서 읽으므로 몇 분 전 값일 수 있다. */
@Component
public class LowestFares {
    /** total은 어른 한 명의 운임에 세금과 수수료를 더한 값이다. */
    public record Day(LocalDate date, String bookingClass, String brand, long total, int seats) {
    }

    @Mapper
    interface Summary {
        @Insert("""
                MERGE INTO lowest_fare t
                USING (SELECT f.origin, f.destination, TRUNC(f.departure_at) AS departure_date, i.booking_class,
                              MIN(i.amount) AS amount, SUM(i.available) AS seats
                         FROM flight f JOIN inventory i ON i.flight_id = f.id
                        WHERE f.departure_at > #{open} AND i.available > 0
                        GROUP BY f.origin, f.destination, TRUNC(f.departure_at), i.booking_class) s
                   ON (t.origin = s.origin AND t.destination = s.destination AND t.departure_date = s.departure_date
                       AND t.booking_class = s.booking_class)
                 WHEN MATCHED THEN UPDATE SET t.amount = s.amount, t.seats = s.seats, t.updated_at = #{now}
                 WHEN NOT MATCHED THEN INSERT (origin, destination, departure_date, booking_class, amount, seats, updated_at)
                      VALUES (s.origin, s.destination, s.departure_date, s.booking_class, s.amount, s.seats, #{now})""")
        void refresh(@Param("open") LocalDateTime open, @Param("now") LocalDateTime now);

        /** 이번에 갱신되지 않은 날은 매진됐거나 지나간 날이다. */
        @Delete("DELETE FROM lowest_fare WHERE updated_at < #{now}")
        void removeGone(@Param("now") LocalDateTime now);

        @Select("""
                SELECT l.departure_date AS "DATE", l.booking_class, b.name AS brand, l.amount + (SELECT SUM(adult) FROM surcharge) AS total, l.seats
                  FROM lowest_fare l JOIN fare_brand b ON b.booking_class = l.booking_class
                 WHERE l.origin = #{origin} AND l.destination = #{destination}
                   AND l.departure_date BETWEEN #{from} AND #{to}
                 ORDER BY l.departure_date, l.amount""")
        List<Day> days(@Param("origin") String origin, @Param("destination") String destination, @Param("from") LocalDate from, @Param("to") LocalDate to);
    }

    private final Summary summary;
    private final Clock clock;

    LowestFares(Summary summary, Clock clock) {
        this.summary = summary;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 120_000)
    @Transactional
    public void refresh() {
        LocalDateTime now = LocalDateTime.now(clock).withNano(0);
        try {
            summary.refresh(now.plus(FlightService.SALES_CLOSE), now);
        } catch (DuplicateKeyException e) {
            return;   // 다른 서버가 같은 순간에 같은 날의 값을 새로 넣었다
        }
        summary.removeGone(now);
    }

    @Transactional(readOnly = true)
    public List<Day> between(String origin, String destination, LocalDate from, LocalDate to) {
        return summary.days(origin.toUpperCase(), destination.toUpperCase(), from, to);
    }
}
