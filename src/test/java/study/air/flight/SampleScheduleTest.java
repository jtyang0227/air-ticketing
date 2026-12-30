package study.air.flight;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.AirTest;
import study.air.cabin.Cabins;

class SampleScheduleTest extends AirTest {
    @Autowired TransactionTemplate tx;
    @Autowired Cabins cabins;
    @Autowired FlightService service;

    @Test
    void 서버_두_대가_함께_켜져도_둘_다_뜨고_시간표는_한_벌이다() throws Exception {
        SampleSchedule schedule = new SampleSchedule(flights, cabins, clock);
        assertThat(together(2, no -> tx.executeWithoutResult(t -> schedule.run(null)))).containsOnly("OK");
        assertThat(count("flight")).isEqualTo(30 * 8);
        assertThat(count("inventory")).isEqualTo(30 * 8 * 3);
    }

    @Test
    void 비행기_네_가지가_다니고_팔_좌석은_비행기의_좌석과_같다() {
        tx.executeWithoutResult(t -> new SampleSchedule(flights, cabins, clock).run(null));

        for (Map<String, Object> flight : jdbc.queryForList("SELECT f.cabin, SUM(i.capacity) seats FROM flight f JOIN inventory i ON i.flight_id = f.id GROUP BY f.id, f.cabin")) {
            assertThat(((Number) flight.get("SEATS")).intValue()).isEqualTo(cabins.of((String) flight.get("CABIN")).capacity());
        }
        shelf.refill();
        assertThat(service.planes()).extracting(p -> p.cabin().aircraft() + " " + p.cabin().capacity() + " " + p.flightNos()).containsExactly(
                "A321neo 194 [ZX109, ZX110]", "737-800 189 [ZX101, ZX102]", "737-800 174 [ZX105, ZX106]", "ATR 72-600 70 [ZX301, ZX302]");
    }
}
