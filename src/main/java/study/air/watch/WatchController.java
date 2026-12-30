package study.air.watch;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WatchController {
    /** connections는 이 서버가 함께 쓸 수 있는 데이터베이스 연결의 수다. */
    record Screen(int connections, Watch.Report report) {
    }

    private final Watch watch;
    private final Meter meter;

    WatchController(Watch watch, Meter meter) {
        this.watch = watch;
        this.meter = meter;
    }

    @GetMapping("/api/desk/watch")
    Screen watch() {
        return new Screen(meter.most(), watch.report());
    }
}
