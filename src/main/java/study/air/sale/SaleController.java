package study.air.sale;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sales")
class SaleController {
    /** 손님 컴퓨터의 시계는 틀릴 수 있어서, 남은 시간은 서버 시각으로 센다. */
    record View(Sale sale, List<SaleBoard.Item> items, boolean soldOut, LocalDateTime serverTime) {
    }

    private final SaleService service;
    private final Clock clock;

    SaleController(SaleService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping
    List<Sale> list() {
        return service.notClosed();
    }

    @GetMapping("/{id}")
    View view(@PathVariable long id) {
        SaleBoard board = service.board(id);
        return new View(board.sale(), board.items(), board.soldOut(), LocalDateTime.now(clock));
    }

    @PostMapping("/{id}/line")
    Place enter(@PathVariable long id) {
        return service.enter(id);
    }

    @GetMapping("/{id}/line/{token}")
    Place look(@PathVariable long id, @PathVariable String token) {
        return service.look(id, token);
    }
}
