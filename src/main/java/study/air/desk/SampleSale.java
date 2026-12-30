package study.air.desk;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import study.air.common.BookingException;
import study.air.news.NewsService;
import study.air.sale.SaleService;

/** 앱을 켰을 때 열릴 특가가 하나도 없으면, 사흘 뒤에 열리는 특가를 만들고 첫 화면에 알린다. 시간표(SampleSchedule)와 처음 공지(SampleNews)를 채운 다음에 한다. */
@Component
@Order(1)
@ConditionalOnBooleanProperty("air.seed")
class SampleSale implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SampleSale.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final List<String> FLIGHTS = List.of("ZX101", "ZX109");
    private static final int SEATS = 20;
    private static final long AMOUNT = 19_900;
    private static final int ADMIT = 10;

    private final SalePlan plans;
    private final SaleService sales;
    private final NewsService news;
    private final Clock clock;

    SampleSale(SalePlan plans, SaleService sales, NewsService news, Clock clock) {
        this.plans = plans;
        this.sales = sales;
        this.news = news;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!sales.notClosed().isEmpty()) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        LocalDateTime opensAt = today.plusDays(3).atTime(10, 0);
        LocalDateTime closesAt = today.plusDays(5).atTime(22, 0);
        List<Long> flights = plans.candidates("GMP", "CJU", today.plusDays(15), today.plusDays(17)).stream()
                .filter(f -> FLIGHTS.contains(f.flightNo()) && f.left() >= SEATS).map(SalePlan.Candidate::flightId).toList();
        if (flights.isEmpty()) {
            return;
        }
        try {
            long id = plans.open(new SalePlan.Wish("제주 특가", opensAt, closesAt, ADMIT, SEATS, AMOUNT, flights));
            long total = sales.board(id).items().getFirst().total();
            news.announce("김포에서 제주까지 %,d원, %s에 엽니다".formatted(total, opensAt.format(TIME)), """
                    아침 7시 10분과 저녁 6시 40분에 김포를 떠나는 편을 한 편에 %d석씩 팝니다. 운임 %,d원에 세금과 수수료를 더한 어른 한 명의 편도 값입니다.

                    여는 시각부터 줄을 서실 수 있고, 먼저 오신 순서로 한 번에 %d명씩 들어가 예약합니다. 기다리는 동안 앞에 몇 명이 있는지 보여 드리고, 모두 팔리면 바로 알려 드립니다.""".formatted(SEATS, AMOUNT, ADMIT), today.atStartOfDay(), closesAt);
        } catch (BookingException e) {
            log.info("함께 켜진 다른 서버가 먼저 만들었거나 좌석이 모자라 특가를 만들지 않습니다: {}", e.getMessage());
        }
    }
}
