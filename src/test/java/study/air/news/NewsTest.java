package study.air.news;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import study.air.AirTest;
import study.air.boarding.CheckIn;
import study.air.disruption.Rebooking;
import study.air.fare.FareMapper;
import study.air.fare.Fares;
import study.air.flight.FlightService;

class NewsTest extends AirTest {
    @Autowired NewsService service;
    @Autowired NewsMapper mapper;
    @Autowired Fares fares;
    private LocalDateTime now;

    @BeforeEach
    void readNow() {
        now = LocalDateTime.now(clock).withNano(0);
    }

    @Test
    void 정한_때에_저절로_보이고_저절로_내려간다() {
        service.write(draft("내일부터 보일 공지", now.plusDays(1), now.plusDays(2), false));
        assertThat(titles()).isEmpty();
        clock.forward(Duration.ofDays(1).plusSeconds(1));
        assertThat(fresh()).containsExactly("내일부터 보일 공지");
        clock.forward(Duration.ofDays(1));
        assertThat(fresh()).isEmpty();
        assertThat(service.all()).hasSize(1);
    }

    @Test
    void 위에_붙인_것부터_새것_순서로_보인다() {
        service.write(draft("어제", now.minusDays(1), null, false));
        service.write(draft("붙인 옛것", now.minusDays(9), null, true));
        service.write(draft("오늘", now.minusHours(1), null, false));
        assertThat(titles()).containsExactly("붙인 옛것", "오늘", "어제");
        assertThat(service.all()).extracting(News::title).containsExactly("오늘", "어제", "붙인 옛것");
    }

    @Test
    void 두_직원이_함께_고치면_먼저_고친_글을_덮어쓰지_않는다() throws Exception {
        long id = service.write(draft("처음 글", now.minusHours(1), null, false));

        List<String> outcome = together(5, i -> service.change(id, 1, draft("고친 글 " + i, now.minusHours(1), null, false)));

        assertThat(outcome).filteredOn("OK"::equals).hasSize(1);
        assertThat(outcome).filteredOn(code -> !code.equals("OK")).containsOnly("NEWS_CHANGED");
        assertThat(service.all()).singleElement().satisfies(n -> assertThat(n.version()).isEqualTo(2));
        service.change(id, 2, draft("다시 본 뒤에 고친 글", now.minusHours(1), null, true));
        assertThat(titles()).containsExactly("다시 본 뒤에 고친 글");
    }

    @Test
    void 보이던_공지는_내리고_아직_보이지_않은_공지는_지운다() {
        long seen = service.write(draft("보이는 공지", now, null, false));
        long next = service.write(draft("다음 주 공지", now.plusDays(7), null, false));

        service.close(seen);
        service.close(next);

        clock.forward(Duration.ofSeconds(2));
        assertThat(fresh()).isEmpty();
        assertThat(service.all()).extracting(News::title, n -> n.ended(LocalDateTime.now(clock))).containsExactly(tuple("보이는 공지", true));
        assertCode("NEWS_CLOSED", () -> service.close(seen));
        assertCode("NEWS_NOT_FOUND", () -> service.close(next));
    }

    @Test
    void 내리는_때가_올리는_때보다_앞서면_받지_않는다() {
        assertCode("NEWS_PERIOD", () -> service.write(draft("거꾸로", now, now, false)));
        long id = service.write(draft("바른 글", now, null, false));
        assertCode("NEWS_PERIOD", () -> service.change(id, 1, draft("거꾸로", now, now.minusDays(1), false)));
        assertCode("NEWS_NOT_FOUND", () -> service.change(-1, 1, draft("없는 글", now, null, false)));
    }

    @Test
    void 처음_올려_둔_공지의_숫자는_코드가_쓰는_값이다() {
        new SampleNews(mapper, service, clock).run(null);
        new SampleNews(mapper, service, clock).run(null);   // 다시 켜도 늘어나지 않는다

        assertThat(service.shown()).hasSize(3);
        FareMapper.Surcharge fuel = fares.conditions().surcharges().stream().filter(s -> s.code().equals("YQ")).findFirst().orElseThrow();
        assertThat(body(News.Kind.FARE)).contains("편도 %,d원".formatted(fuel.adult()));
        assertThat(fuel).satisfies(s -> assertThat(List.of(s.child() == s.adult(), s.infant() == 0, s.refundable())).containsOnly(true));
        assertThat(body(News.Kind.GUIDE)).contains("%d시간 전부터 %d분 전까지".formatted(FlightService.CHECK_IN_OPENS.toHours(), FlightService.CHECK_IN_CLOSES.toMinutes()), "만 " + CheckIn.EXIT_ROW_AGE + "세 이상");
        assertThat(body(News.Kind.FLIGHT)).contains(Rebooking.TOLD_DELAY + "분 이상");
    }

    private String body(News.Kind kind) {
        return service.shown().stream().filter(n -> n.kind() == kind).findFirst().orElseThrow().body();
    }

    private List<String> titles() {
        return service.shown().stream().map(News.Shown::title).toList();
    }

    /** 손님에게는 10초까지 묵은 목록이 보인다. 시험의 시계는 그 10초를 건너뛰지 못하므로 데이터베이스를 바로 본다. */
    private List<String> fresh() {
        return mapper.shown(LocalDateTime.now(clock), 100).stream().map(News.Shown::title).toList();
    }

    private static News.Draft draft(String title, LocalDateTime startsAt, LocalDateTime endsAt, boolean pinned) {
        return new News.Draft(News.Kind.GUIDE, title, "글입니다.", startsAt, endsAt, pinned);
    }
}
