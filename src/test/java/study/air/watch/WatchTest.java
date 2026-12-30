package study.air.watch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import study.air.AirTest;
import study.air.flight.FlightService;
import study.air.payment.PaymentCompany;
import study.air.sale.SaleService;

class WatchTest extends AirTest {
    @Autowired Watch shared;
    @Autowired Meter meter;
    @Autowired FlightService search;
    @Autowired SaleService sales;
    @Autowired PaymentCompany company;
    @Autowired StringRedisTemplate redis;
    private final Still time = new Still();
    private Watch watch;

    @BeforeEach
    void start() {
        watch = new Watch(time);
    }

    @Test
    void 걸린_시간은_실제보다_짧게_말하지_않고_많아야_십분의_일_길게_말한다() {
        for (int i = 0; i < 2000; i++) {
            long nanos = ThreadLocalRandom.current().nextLong(200_000, 60_000_000_000L);
            int bin = Times.bin(nanos);
            assertThat(Times.within(0.5, b -> b == bin ? 1 : 0)).isBetween(nanos / 1e6 - 0.05, nanos / 1e6 * 1.1 + 0.05);
        }
        assertThat(Times.bin(Long.MAX_VALUE)).isEqualTo(Times.BINS - 1);
        assertThat(Times.within(0.5, b -> 0)).isNull();
    }

    @Test
    void 절반과_백_건_가운데_아흔다섯_건이_걸린_시간을_말한다() {
        for (int i = 1; i <= 100; i++) {
            watch.answered(Kind.SEARCH, i * 1_000_000L, false);
        }
        time.forward(Duration.ofSeconds(1));
        assertThat(watch.report().all()).satisfies(r -> {
            assertThat(r.requests()).isEqualTo(100);
            assertThat(r.median()).isBetween(50.0, 55.0);
            assertThat(r.slow()).isBetween(95.0, 104.5);
        });
    }

    @Test
    void 지금의_1초는_끝난_뒤에_보이고_5분이_지나면_사라진다() {
        watch.answered(Kind.BOOK, 3_000_000, true);
        watch.ran("study.air.pnr.PnrMapper.find", 2_000_000);
        watch.ran("study.air.common.WorkQueue$Items.add", 1_000_000);
        watch.connections(7, 0);
        watch.connections(3, 4);
        watch.waiting(12);
        assertThat(watch.report().all().requests()).isZero();

        time.forward(Duration.ofSeconds(1));
        Watch.Report seen = watch.report();
        assertThat(seen.until()).isEqualTo(LocalDateTime.now(time).withNano(0));
        assertThat(List.of(seen.seconds().requests().size(), last(seen.seconds().requests()), last(seen.seconds().failed()), last(seen.seconds().active()), last(seen.seconds().pending()), last(seen.seconds().waiting())))
                .containsExactly(Watch.WINDOW, 1, 1, 7, 4, 12);
        assertThat(seen.kinds()).singleElement().satisfies(k -> assertThat(List.of(k.kind(), k.requests(), k.failed())).containsExactly(Kind.BOOK, 1L, 1L));
        assertThat(seen.statements()).containsExactly(new Watch.Statement("PnrMapper.find", "resources/mapper/PnrMapper.xml", 1, 2, 2), new Watch.Statement("WorkQueue.Items.add", "java/study/air/common/WorkQueue.java", 1, 1, 1));

        time.forward(Duration.ofSeconds(Watch.WINDOW - 1));
        assertThat(watch.report().seconds().requests().getFirst()).isEqualTo(1);
        time.forward(Duration.ofSeconds(1));
        assertThat(watch.report()).satisfies(r -> assertThat(List.of(r.all().requests(), (long) r.kinds().size(), (long) r.statements().size())).containsExactly(0L, 0L, 0L));

        watch.answered(Kind.AIR, 1_000_000, false);   // 5분 전과 같은 자리를 다시 쓴다
        time.forward(Duration.ofSeconds(1));
        assertThat(watch.report().kinds()).extracting(Watch.Requests::kind).containsExactly(Kind.AIR);
    }

    @Test
    void 여러_손님이_한꺼번에_와도_빠뜨리지_않고_센다() throws Exception {
        together(20, i -> {
            for (int n = 0; n < 1000; n++) {
                watch.answered(Kind.values()[(i + n) % Kind.values().length], 1_000_000, n % 10 == 0);
                watch.ran("study.air.flight.FlightMapper.search", 1_000_000);
            }
        });
        time.forward(Duration.ofSeconds(1));
        assertThat(List.of(watch.report().all().requests(), watch.report().all().failed(), watch.report().statements().getFirst().count())).containsExactly(20_000L, 2_000L, 20_000L);
    }

    @Test
    void 요청을_주소로_나누고_연습과_이_화면의_요청은_세지_않는다() {
        Map.ofEntries(Map.entry("GET /api/flights", Kind.SEARCH), Map.entry("POST /api/quotes", Kind.SEARCH), Map.entry("GET /api/news", Kind.SEARCH),
                Map.entry("GET /api/sales/3/line/abc", Kind.LINE), Map.entry("POST /api/pnrs", Kind.BOOK), Map.entry("GET /api/pnrs/ABC234", Kind.BOOK), Map.entry("GET /api/pnrs/ABC234/refund", Kind.BOOK),
                Map.entry("POST /api/pnrs/ABC234/refund", Kind.PAY), Map.entry("POST /api/pnrs/ABC234/extras/7/cancel", Kind.PAY), Map.entry("POST /api/pnrs/ABC234/cancel", Kind.BOOK),
                Map.entry("POST /api/pnrs/ABC234/segments/1/reissue", Kind.PAY), Map.entry("POST /api/pnrs/ABC234/segments/1/check-in", Kind.BOARD), Map.entry("GET /api/pnrs/ABC234/segments/1/seats", Kind.BOARD),
                Map.entry("POST /api/gates/3/scan", Kind.BOARD), Map.entry("GET /api/desk/pnrs", Kind.DESK), Map.entry("GET /api/work", Kind.DESK), Map.entry("POST /api/agent/conversations", Kind.AIR))
                .forEach((request, kind) -> assertThat(Kind.of(request.split(" ")[0], request.split(" ")[1])).as(request).isEqualTo(kind));
        for (String path : List.of("/api/desk/watch", "/api/practice/sales", "/index.html", "/actuator/health")) {
            assertThat(Kind.of("GET", path)).as(path).isNull();
        }
    }

    @Test
    void 규칙에_따른_거절은_실패가_아니고_서버의_잘못은_실패다() throws Exception {
        answer(200);
        answer(409);
        answer(503);
        assertThatThrownBy(() -> pass((request, response) -> { throw new IllegalStateException("잘못"); })).isInstanceOf(IllegalStateException.class);
        time.forward(Duration.ofSeconds(1));
        assertThat(watch.report().kinds()).singleElement().satisfies(k -> assertThat(List.of(k.requests(), k.failed())).containsExactly(4L, 2L));
    }

    @Test
    void SQL의_이름과_줄_선_손님과_연결을_본다() {
        clock.forward(Duration.ofDays(400));   // 앞의 시험들이 돌린 SQL과 섞이지 않는 때로 간다
        long flight = flight("ZX901", LocalDateTime.now(clock).plusDays(3).withNano(0), "K", 4);
        long sale = sales.create("특가", LocalDateTime.now(clock).minusMinutes(1), LocalDateTime.now(clock).plusHours(1), 1, "K", List.of(flight));
        sales.forgetSeats();
        for (int i = 0; i < 4; i++) {
            sales.enter(sale);
        }
        meter.line();
        meter.connections();
        clock.forward(Duration.ofSeconds(1));

        Watch.Report seen = shared.report();
        assertThat(seen.statements()).extracting(Watch.Statement::name).contains("SaleMapper.items");
        assertThat(seen.statements()).allMatch(s -> Files.exists(Path.of("src/main", s.file())));
        assertThat(seen.seconds().waiting()).contains(3);
        assertThat(meter.most()).isPositive();
    }

    @Test
    void 바깥_회사를_기다린_시간은_요청에서_빼고_따로_센다() throws Exception {
        pass((request, response) -> {
            LockSupport.parkNanos(60_000_000);
            watch.waited("결제 회사", 60_000_000, true);
            watch.waited("결제 회사", 1_000_000, false);
        });
        time.forward(Duration.ofSeconds(1));
        Watch.Report seen = watch.report();
        assertThat(seen.kinds()).singleElement().satisfies(k -> assertThat(k.median()).isLessThan(30));
        assertThat(seen.outside()).singleElement().satisfies(c -> {
            assertThat(List.of(c.name(), c.calls(), c.lost())).containsExactly("결제 회사", 2L, 1L);
            assertThat(c.slow()).isBetween(60.0, 66.1);
        });
    }

    @Test
    void 카드사의_거절은_답이고_돌아오지_않은_답만_잃은_것으로_센다() throws Exception {
        assertThat(AopUtils.isAopProxy(company)).isTrue();   // 서버가 쓰는 것에도 끼워져 있다
        PaymentCompany timed = (PaymentCompany) new OutsideTimer(new ObjectProvider<>() {
            @Override
            public Watch getObject() {
                return watch;
            }
        }).postProcessAfterInitialization(company, "company");
        timed.approve(1, 1000, "practice-card-1111");
        assertThatThrownBy(() -> timed.approve(2, 1000, "practice-card-0002")).isInstanceOf(PaymentCompany.Declined.class);
        assertThatThrownBy(() -> timed.approve(3, 1000, "practice-card-0004")).isInstanceOf(PaymentCompany.NoAnswer.class);
        time.forward(Duration.ofSeconds(1));
        assertThat(watch.report().outside()).singleElement().satisfies(c -> assertThat(List.of(c.name(), c.calls(), c.lost())).containsExactly("결제 회사", 3L, 1L));
    }

    @Test
    void 매진되었거나_창을_닫고_떠난_손님은_기다리는_손님으로_세지_않는다() throws Exception {
        long flight = flight("ZX901", LocalDateTime.now(clock).plusDays(3).withNano(0), "K", 4);
        long sale = sales.create("특가", LocalDateTime.now(clock).minusMinutes(1), LocalDateTime.now(clock).plusHours(1), 1, "K", List.of(flight));
        sales.forgetSeats();
        for (int i = 0; i < 4; i++) {
            sales.enter(sale);
        }
        assertThat(sales.waiting()).isEqualTo(3);

        String line = "sale:{" + sale + "}:";
        for (String guest : redis.opsForZSet().range(line + "waiting", 0, 1)) {
            redis.opsForZSet().add(line + "seen", guest, 1);   // 두 명은 오래전에 소식이 끊겼다
        }
        assertThat(sales.waiting()).isEqualTo(2);   // 남은 한 명과, 입장해서 고르고 있는 한 명까지는 소식이 있다

        jdbc.update("UPDATE inventory SET available = 0 WHERE flight_id = ?", flight);
        Thread.sleep(1100);   // 남은 좌석은 1초에 한 번쯤 다시 읽는다
        assertThat(sales.waiting()).isZero();
        jdbc.update("UPDATE inventory SET available = capacity WHERE flight_id = ?", flight);
    }

    private void answer(int status) throws Exception {
        pass((request, response) -> ((MockHttpServletResponse) response).setStatus(status));
    }

    private void pass(FilterChain chain) throws Exception {
        new RequestTimer(watch).doFilter(new MockHttpServletRequest("POST", "/api/pnrs"), new MockHttpServletResponse(), chain);
    }

    private static <T> T last(List<T> values) {
        return values.getLast();
    }

    /** 멈춰 있는 시계. 1초가 넘어가는 순간에 시험이 걸리면 바로 앞의 1초를 볼 수 없다. */
    private static class Still extends Clock {
        private Instant now = Instant.parse("2027-01-05T03:00:00Z");

        void forward(Duration time) {
            now = now.plus(time);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
