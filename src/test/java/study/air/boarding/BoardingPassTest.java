package study.air.boarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

import study.air.fare.PassengerType;
import study.air.flight.Flight;

/** 탑승권 글자가 업계 규격과 같은지. */
class BoardingPassTest {
    @Test
    void IATA_안내서에_실린_탑승권을_읽는다() {
        BoardingPass pass = BoardingPass.read("M1LEOPOLD/EMR         EZQ7O92 GVALHRBA 00723319C002F00009100");

        assertThat(pass).isEqualTo(new BoardingPass("LEOPOLD/EMR", "ZQ7O92", "GVA", "LHR", "BA723", 319, "2F", 9));
    }

    @Test
    void 우리_탑승권은_60자이고_다시_읽으면_같다() {
        Flight flight = new Flight(7, "ZX101", "GMP", "CJU", LocalDateTime.of(2027, 1, 5, 7, 10), LocalDateTime.of(2027, 1, 5, 8, 20), 0, false, "OLD-94");
        Traveller who = new Traveller(1, PassengerType.ADULT, null, "HONG", "GILDONG", null, "0000000000001", 1, "CKIN", null, "12A", 25, null);
        BoardingPass pass = BoardingPass.of(who, "K7QX2M", flight);

        assertThat(pass.code()).hasSize(60).isEqualTo("M1HONG/GILDONG        EK7QX2M GMPCJUZX 0101 005Y012A0025 100");
        assertThat(BoardingPass.read(pass.code())).isEqualTo(pass);
        assertThat(pass.isFor(flight)).isTrue();
    }

    @Test
    void 긴_이름은_잘라서라도_60자를_지킨다() {
        Flight flight = new Flight(7, "ZX9001", "GMP", "CJU", LocalDateTime.of(2027, 12, 31, 7, 10), LocalDateTime.of(2027, 12, 31, 8, 20), 0, false, "OLD-94");
        Traveller who = new Traveller(1, PassengerType.ADULT, null, "WOLFESCHLEGELSTEINHAUSEN", "HUBERT", null, "0000000000001", 1, "CKIN", null, "1A", 1, null);

        assertThat(BoardingPass.of(who, "K7QX2M", flight).code()).hasSize(60);
    }
}
