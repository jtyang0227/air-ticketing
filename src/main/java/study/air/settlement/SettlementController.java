package study.air.settlement;

import java.time.LocalDate;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import study.air.common.WorkQueue;

/** 직원의 정산 화면과, 기계가 끝내지 못해 직원이 볼 일. */
@RestController
class SettlementController {
    private final SettlementService service;
    private final WorkQueue work;

    SettlementController(SettlementService service, WorkQueue work) {
        this.service = service;
        this.work = work;
    }

    @GetMapping("/api/settlements/{date}")
    Settlement settlement(@PathVariable LocalDate date) {
        return service.of(date);
    }

    @PostMapping("/api/settlements/{date}/close")
    Settlement close(@PathVariable LocalDate date) {
        return service.closeUntil(date);
    }

    @GetMapping("/api/work")
    List<WorkQueue.Item> work() {
        return work.open();
    }

    @PostMapping("/api/work/{id}/close")
    void close(@PathVariable long id) {
        work.close(id);
    }
}
