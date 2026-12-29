package study.air.flight;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.AirTest;

class SampleScheduleTest extends AirTest {
    @Autowired LowestFares fares;
    @Autowired TransactionTemplate tx;

    @Test
    void 서버_두_대가_함께_켜져도_둘_다_뜨고_시간표는_한_벌이다() throws Exception {
        SampleSchedule schedule = new SampleSchedule(flights, fares, clock);
        assertThat(together(2, no -> tx.executeWithoutResult(t -> schedule.run(null)))).containsOnly("OK");
        assertThat(count("flight")).isEqualTo(30 * 8);
        assertThat(count("inventory")).isEqualTo(30 * 8 * 3);
    }
}
