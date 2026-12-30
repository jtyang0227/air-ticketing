package study.air.sale;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import study.air.common.Shared;
import study.air.flight.OnSale;
import study.air.flight.SeatClass;

/** 끝나지 않은 특가에 걸린 좌석. 몇 명이 묻든 서버마다 10초에 한 번쯤만 데이터베이스에서 읽는다. */
@Component
public class SaleSeats implements OnSale {
    private final SaleMapper sales;
    private final Clock clock;
    private volatile Shared<Map<SeatClass, Sale>> seats;

    SaleSeats(SaleMapper sales, Clock clock) {
        this.sales = sales;
        this.clock = clock;
        forget();
    }

    Map<SeatClass, Sale> all() {
        return seats.get();
    }

    /** 새 특가를 만든 뒤 이 서버가 바로 알아차리게 한다. 다른 서버는 10초 안에 안다. */
    void forget() {
        seats = new Shared<>(Duration.ofSeconds(10), this::read);
    }

    @Override
    public Offer find(long flightId, String bookingClass) {
        Sale sale = all().get(new SeatClass(flightId, bookingClass));
        return sale == null || !LocalDateTime.now(clock).isBefore(sale.closesAt()) ? null : new Offer(sale.id(), sale.opensAt());
    }

    private Map<SeatClass, Sale> read() {
        LocalDateTime now = LocalDateTime.now(clock);
        Map<Long, Sale> byId = new HashMap<>();
        sales.notClosed(now).forEach(s -> byId.put(s.id(), s));
        Map<SeatClass, Sale> found = new HashMap<>();
        for (SaleMapper.SeatOnSale s : sales.seatsNotClosed(now)) {
            if (byId.containsKey(s.saleId())) {
                found.put(new SeatClass(s.flightId(), s.bookingClass()), byId.get(s.saleId()));
            }
        }
        return found;
    }
}
