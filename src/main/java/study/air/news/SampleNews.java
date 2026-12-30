package study.air.news;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 공지가 하나도 없으면 처음 볼 공지를 올려 둔다. 특가 공지(SampleSale)가 먼저 들어가면 빈 표가 아니게 되므로 그보다 앞서 한다. 글에 적은 숫자가 코드가 쓰는 값과 같은지는 NewsTest가 확인한다. */
@Component
@Order(0)
@ConditionalOnBooleanProperty("air.seed")
class SampleNews implements ApplicationRunner {
    private final NewsMapper mapper;
    private final NewsService news;
    private final Clock clock;

    SampleNews(NewsMapper mapper, NewsService news, Clock clock) {
        this.mapper = mapper;
        this.news = news;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (mapper.count() > 0) {
            return;
        }
        LocalDate today = LocalDate.now(clock);
        write(News.Kind.GUIDE, today.minusDays(12).atTime(10, 0), "탑승 수속은 집에서 마치고 오세요", """
                출발 24시간 전부터 30분 전까지 내 예약에서 자리를 고르고 탑승권을 받을 수 있습니다. 부칠 짐이 없으면 공항에서 바로 보안 검색대로 가시면 됩니다.

                비상구 옆자리에는 비상 때 승무원을 도울 수 있는 만 15세 이상 손님만 앉습니다.""");
        int month = today.minusDays(9).plusMonths(1).getMonthValue();   // 다음 달의 유류할증료는 달이 바뀌기 전에 알린다
        write(News.Kind.FARE, today.minusDays(9).atTime(9, 0), month + "월 유류할증료는 편도 7,700원입니다", month + """
                월에 사는 항공권에는 유류할증료가 한 사람 편도 7,700원 붙습니다. 어른과 어린이가 같고, 어른이 안고 타는 유아에게는 붙지 않습니다.

                유류할증료는 타는 날이 아니라 항공권을 산 날의 금액으로 받습니다. 타지 않은 편의 유류할증료는 특가 항공권이라도 모두 돌려드립니다.""");
        write(News.Kind.FLIGHT, today.minusDays(4).atTime(14, 0), "바람과 눈으로 제주 편이 늦거나 결항될 수 있습니다", """
                제주공항은 바람과 눈, 안개 때문에 비행기가 뜨고 내리지 못하는 때가 있습니다. 공항으로 떠나기 전에 운항 조회에서 타실 편을 확인해 주세요.

                결항하거나 30분 이상 늦어지면 예약에 적은 번호로 문자를 보냅니다. 결항한 편은 자리가 있는 다른 편으로 바꾸어 드리고, 타지 않으시면 수수료 없이 모두 돌려드립니다.""");
    }

    private void write(News.Kind kind, LocalDateTime startsAt, String title, String body) {
        news.write(new News.Draft(kind, title, body, startsAt, null, false));
    }
}
