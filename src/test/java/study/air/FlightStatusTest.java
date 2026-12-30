package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.disruption.Disruption.Reason;
import study.air.disruption.Disruptions;
import study.air.flight.FlightService;
import study.air.flight.FlightStatus;
import study.air.flight.FlightStatus.State;

/** 운항 조회. 상태는 적어 두지 않고 시각으로 정하므로, 시계를 돌려 가며 본다. */
class FlightStatusTest extends AirTest {
    @Autowired FlightService service;
    @Autowired Disruptions disruptions;

    @Test
    void 시간이_흐르면_예정에서_수속_탑승_운항_도착으로_바뀐다() {
        LocalDateTime departure = day.atTime(9, 0);
        flight("ZX101", departure, "Y", 9);

        assertThat(state(departure)).isEqualTo(State.SCHEDULED);
        until(departure.minusHours(24));
        assertThat(state(departure)).isEqualTo(State.CHECK_IN);
        until(departure.minusMinutes(30).minusSeconds(1));
        assertThat(state(departure)).as("수속은 30분 전까지 받는다").isEqualTo(State.CHECK_IN);
        until(departure.minusMinutes(30).plusSeconds(1));
        assertThat(state(departure)).isEqualTo(State.BOARDING);
        until(departure);
        assertThat(state(departure)).isEqualTo(State.FLYING);
        until(departure.plusMinutes(70));
        assertThat(state(departure)).isEqualTo(State.ARRIVED);
    }

    @Test
    void 늦어지면_탑승과_출발과_도착이_함께_밀리고_결항은_시각과_상관없이_결항이다() {
        LocalDateTime departure = day.atTime(9, 0);
        long late = flight("ZX101", departure, "Y", 9);
        disruptions.delay(late, 45, Reason.CONNECTION);
        long lost = flight("ZX103", departure, "Y", 9);
        disruptions.cancel(lost, Reason.WEATHER);

        until(departure.plusMinutes(10));
        assertThat(states(departure)).containsExactly(State.CHECK_IN, State.CANCELLED);
        until(departure.plusMinutes(44));
        assertThat(states(departure)).containsExactly(State.BOARDING, State.CANCELLED);
        until(departure.plusMinutes(70 + 44));
        assertThat(states(departure)).containsExactly(State.FLYING, State.CANCELLED);
        until(departure.plusMinutes(70 + 45));
        assertThat(states(departure)).containsExactly(State.ARRIVED, State.CANCELLED);
    }

    @Test
    void 등급이_여럿이어도_편마다_한_줄이고_모든_노선이_출발_순서로_나온다() {
        long noon = flight("ZX105", day.atTime(12, 0), "Y", 9);
        flights.addInventory(noon, "M", 9, 62_000);
        flight("ZX302", "CJU", "PUS", day.atTime(16, 0), "Y", 9);
        flight("ZX102", "CJU", "GMP", day.atTime(9, 0), "Y", 9);
        flight("ZX101", day.plusDays(1).atTime(7, 0), "Y", 9);

        assertThat(service.status(day)).extracting(FlightStatus::flightNo).containsExactly("ZX102", "ZX105", "ZX302");
        assertThat(service.status(day.plusDays(5))).isEmpty();
    }

    private void until(LocalDateTime time) {
        clock.forward(Duration.between(LocalDateTime.now(clock), time));
    }

    private State state(LocalDateTime departure) {
        return states(departure).getFirst();
    }

    private List<State> states(LocalDateTime departure) {
        return service.status(departure.toLocalDate()).stream().map(FlightStatus::state).toList();
    }
}
