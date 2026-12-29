package study.air;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.fare.Fares;
import study.air.fare.PassengerType;
import study.air.flight.Availability.ClassSeats;
import study.air.flight.FlightService;
import study.air.flight.SeatClass;
import study.air.pnr.Pnr;
import study.air.pnr.PnrService;

/** 검색 진열대는 바뀐 것만 다시 읽는다. 여기서는 무엇이 바뀌어도 다음 검색에 그대로 보이는지 확인한다. */
class ShelfTest extends AirTest {
    @Autowired PnrService pnrs;
    @Autowired FlightService search;
    @Autowired Fares fares;
    @Autowired TransactionTemplate tx;

    @Test
    void 예약하면_줄고_취소하면_다시_늘어난_좌석이_보인다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        assertThat(seats()).containsExactly(5);

        Pnr held = pnrs.book(request(List.of(seg(flight, "Y")), adult(), adult()));
        assertThat(seats()).containsExactly(3);

        pnrs.cancel(held.locator(), "HONG");
        assertThat(seats()).containsExactly(5);
    }

    @Test
    void 먼저_바꾸고_나중에_커밋한_예약도_빠뜨리지_않는다() {
        long slow = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long quick = flight("ZX105", day.atTime(15, 0), "Y", 5);
        assertThat(seats()).containsExactly(5, 5);

        tx.executeWithoutResult(s -> {
            flights.takeSeats(slow, "Y", 1);
            CompletableFuture.runAsync(() -> flights.takeSeats(quick, "Y", 2)).join();
            assertThat(seats()).as("앞의 예약은 아직 커밋하지 않았다").containsExactly(5, 3);
        });

        assertThat(seats()).containsExactly(4, 3);
        flights.returnSeats(slow, "Y", 1);
        flights.returnSeats(quick, "Y", 2);
    }

    @Test
    void 커밋하지_않은_좌석은_그_트랜잭션_안에서_찾아도_진열되지_않는다() {
        long mine = flight("ZX101", day.atTime(9, 0), "Y", 5);
        long other = flight("ZX105", day.atTime(15, 0), "Y", 5);

        tx.executeWithoutResult(s -> {
            flights.takeSeats(mine, "Y", 1);
            CompletableFuture.runAsync(() -> flights.takeSeats(other, "Y", 2)).join();
            assertThat(seats()).containsExactly(5, 3);
            s.setRollbackOnly();
        });

        assertThat(seats()).containsExactly(5, 3);
        flights.returnSeats(other, "Y", 2);
    }

    @Test
    void 세금이_오르면_모든_편의_값이_새로_매겨지고_예약할_때의_값과_같다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        flight("ZX101", day.plusDays(1).atTime(9, 0), "Y", 5);
        long before = shown().getFirst().total();

        jdbc.update("UPDATE surcharge SET adult = adult + 1100 WHERE code = 'YQ'");
        try {
            assertThat(shown().getFirst().total()).isEqualTo(before + 1100)
                    .isEqualTo(fares.quote(List.of(PassengerType.ADULT), List.of(new SeatClass(flight, "Y"))).total());
            assertThat(search.search("GMP", "CJU", day.plusDays(1), 1).getFirst().classes().getFirst().total()).isEqualTo(before + 1100);
        } finally {
            jdbc.update("UPDATE surcharge SET adult = adult - 1100 WHERE code = 'YQ'");
        }
    }

    @Test
    void 표에서_직접_지운_편은_다시_채울_때_사라진다() {
        long flight = flight("ZX101", day.atTime(9, 0), "Y", 5);
        assertThat(seats()).containsExactly(5);

        jdbc.update("DELETE FROM inventory WHERE flight_id = ?", flight);
        jdbc.update("DELETE FROM flight WHERE id = ?", flight);
        shelf.refill();

        assertThat(seats()).isEmpty();
    }

    /** 빈 데이터베이스로 처음 켜면 이렇게 된다. Oracle이 도중에 조인 방법을 바꾸는 계획을 고르고, 그 계획은 커밋 번호 하나를 잃어버린다. */
    @Test
    void 표가_비었을_때_세운_실행_계획으로도_모든_편이_보인다() {
        for (int i = 0; i < 60; i++) {
            flight("ZX101", day.atTime(9, 0).plusMinutes(i), "Y", 5);
        }
        List<String> tables = List.of("FLIGHT", "INVENTORY");
        tables.forEach(t -> jdbc.execute("BEGIN DBMS_STATS.SET_TABLE_STATS(USER, '" + t + "', numrows => 1, numblks => 1, no_invalidate => FALSE); END;"));
        try {
            shelf.refill();
            assertThat(seats()).hasSize(60);
        } finally {
            tables.forEach(t -> jdbc.execute("BEGIN DBMS_STATS.DELETE_TABLE_STATS(USER, '" + t + "', no_invalidate => FALSE); END;"));
        }
    }

    private List<Integer> seats() {
        return shown().stream().map(ClassSeats::bookableSeats).toList();
    }

    private List<ClassSeats> shown() {
        return search.search("GMP", "CJU", day, 1).stream().flatMap(f -> f.classes().stream()).toList();
    }
}
