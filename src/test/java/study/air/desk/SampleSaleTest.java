package study.air.desk;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.flight.Availability;
import study.air.flight.FlightService;
import study.air.flight.LowestFares;
import study.air.news.NewsService;
import study.air.sale.Sale;
import study.air.sale.SaleBoard;
import study.air.sale.SaleService;

/** 켜자마자 특가 화면이 비어 있지 않게 해 두는 일과, 특가에 걸린 좌석이 검색에 어떻게 보이는지. */
class SampleSaleTest extends AirTest {
    @Autowired SalePlan plans;
    @Autowired SaleService sales;
    @Autowired NewsService news;
    @Autowired FlightService search;
    @Autowired LowestFares lowest;
    private LocalDate first;

    @BeforeEach
    void timetable() {
        sales.forgetSeats();
        first = LocalDate.now(clock).plusDays(15);
        for (int i = 0; i < 3; i++) {
            for (var f : List.of(List.of("ZX101", 7), List.of("ZX105", 12), List.of("ZX109", 18))) {
                long id = flight((String) f.get(0), first.plusDays(i).atTime((int) f.get(1), 10), "Y", 60);
                flights.addInventory(id, "M", 30, 62_000);
                flights.addInventory(id, "K", 4, 29_600);
            }
        }
        shelf.refill();
    }

    @Test
    void 열릴_특가가_없으면_사흘_뒤에_열리는_특가를_만들고_알린다() {
        run();
        run();   // 다시 켜도 늘어나지 않는다

        assertThat(sales.notClosed()).singleElement().satisfies(s -> assertThat(s.opensAt()).isEqualTo(LocalDate.now(clock).plusDays(3).atTime(10, 0)));
        SaleBoard board = sales.board(sales.notClosed().getFirst().id());
        assertThat(board.items()).hasSize(6).allSatisfy(i -> assertThat(List.of(i.available(), i.amount(), i.total())).containsExactly(20, 19_900L, 32_600L));
        assertThat(board.items()).extracting(SaleBoard.Item::flightNo).containsOnly("ZX101", "ZX109");
        assertThat(count("news")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT title FROM news WHERE pinned = 1", String.class)).startsWith("김포에서 제주까지 32,600원, ");
    }

    @Test
    void 빈_좌석이_모자란_편은_빼고_만든다() {
        jdbc.update("UPDATE inventory SET available = 0, closed = 1 WHERE flight_id IN (SELECT id FROM flight WHERE flight_no = 'ZX101')");
        run();
        assertThat(sales.board(sales.notClosed().getFirst().id()).items()).extracting(SaleBoard.Item::flightNo).containsExactly("ZX109", "ZX109", "ZX109");
    }

    @Test
    void 특가에_걸린_좌석은_검색에서_특가라고_알리고_최저가_달력에서는_뺀다() {
        run();
        Sale sale = sales.notClosed().getFirst();

        List<Availability> day = search.search("GMP", "CJU", first, 1);
        assertThat(day).extracting(Availability::flightNo).containsExactly("ZX101", "ZX105", "ZX109");
        assertThat(seat(day, 0, "K").sale()).satisfies(o -> assertThat(List.of(o.saleId(), o.opensAt())).containsExactly(sale.id(), sale.opensAt()));
        assertThat(List.of(seat(day, 0, "K").total(), seat(day, 1, "K").total())).containsExactly(32_600L, 42_300L);
        assertThat(java.util.stream.Stream.of(seat(day, 0, "Y"), seat(day, 1, "K"))).allSatisfy(c -> assertThat(c.sale()).isNull());
        assertThat(lowest.between("GMP", "CJU", first, first).getFirst()).satisfies(d -> assertThat(List.of(d.bookingClass(), d.total(), d.seats())).containsExactly("K", 42_300L, 4));

        plans.close(sale.id());
        assertThat(seat(search.search("GMP", "CJU", first, 1), 0, "K").sale()).isNull();
    }

    private void run() {
        new SampleSale(plans, sales, news, clock).run(null);
    }

    private static Availability.ClassSeats seat(List<Availability> flights, int i, String bookingClass) {
        return flights.get(i).classes().stream().filter(c -> c.bookingClass().equals(bookingClass)).findFirst().orElseThrow();
    }
}
