package study.air.watch;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

import study.air.sale.SaleService;

/** 요청을 세는 것만으로는 보이지 않는 것을 때마다 들여다본다. */
@Component
class Meter {
    private final Watch watch;
    private final HikariDataSource connections;
    private final SaleService sales;

    Meter(Watch watch, HikariDataSource connections, SaleService sales) {
        this.watch = watch;
        this.connections = connections;
        this.sales = sales;
    }

    int most() {
        return connections.getMaximumPoolSize();
    }

    /** 연결이 모자라는 것은 1초가 안 되어 지나가기도 하므로 자주 본다. */
    @Scheduled(fixedRate = 100)
    void connections() {
        HikariPoolMXBean pool = connections.getHikariPoolMXBean();
        if (pool != null) {   // 아직 아무도 연결을 쓰지 않았다
            watch.connections(pool.getActiveConnections(), pool.getThreadsAwaitingConnection());
        }
    }

    @Scheduled(fixedRate = 1000)
    void line() {
        watch.waiting((int) sales.waiting());
    }
}
