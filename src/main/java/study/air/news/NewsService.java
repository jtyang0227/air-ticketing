package study.air.news;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import study.air.common.BookingException;
import study.air.common.NewId;
import study.air.common.Shared;

/** 직원이 홈페이지 공지를 쓰고, 고치고, 내린다. 첫 화면에 늘 나오는 글이라 손님이 볼 때마다 데이터베이스를 읽지 않는다. */
@Service
public class NewsService {
    private static final int MOST = 100;
    private static final Duration FRESH = Duration.ofSeconds(10);

    private final NewsMapper news;
    private final TransactionTemplate tx;
    private final Clock clock;
    private volatile Shared<List<News.Shown>> shown;

    NewsService(NewsMapper news, TransactionTemplate tx, Clock clock) {
        this.news = news;
        this.tx = tx;
        this.clock = clock;
        forget();
    }

    List<News.Shown> shown() {
        return shown.get();
    }

    List<News> all() {
        return news.all(MOST);
    }

    long write(News.Draft draft) {
        checkPeriod(draft);
        NewId key = new NewId();
        news.insert(key, draft);
        forget();
        return key.getId();
    }

    /** 특가를 여는 동안 목록의 맨 위에서 알린다. */
    public void announce(String title, String body, LocalDateTime startsAt, LocalDateTime endsAt) {
        write(new News.Draft(News.Kind.SALE, title, body, startsAt, endsAt, true));
    }

    /** version은 직원이 화면에서 본 것이다. 그사이 다른 직원이 고쳤으면 덮어쓰지 않고 멈춘다. */
    void change(long id, int version, News.Draft draft) {
        checkPeriod(draft);
        tx.executeWithoutResult(s -> {
            if (existing(id).version() != version) {
                throw BookingException.conflict("NEWS_CHANGED", "그사이 다른 직원이 이 공지를 고쳤습니다. 지금 글을 다시 보고 고쳐 주세요.");
            }
            news.update(id, draft);
        });
        forget();
    }

    /** 보이던 공지는 지금 내리고, 아직 보이지 않은 공지는 지운다. */
    void close(long id) {
        tx.executeWithoutResult(s -> {
            LocalDateTime now = LocalDateTime.now(clock).withNano(0);
            News one = existing(id);
            if (one.ended(now)) {
                throw BookingException.conflict("NEWS_CLOSED", "이미 내린 공지입니다.");
            }
            if (now.isBefore(one.startsAt())) {
                news.delete(id);
            } else {
                news.end(id, now.isAfter(one.startsAt()) ? now : now.plusSeconds(1));   // 올린 그 초에 내려도 보인 때가 0초일 수는 없다
            }
        });
        forget();
    }

    private News existing(long id) {
        News one = news.lock(id);
        if (one == null) {
            throw BookingException.notFound("NEWS_NOT_FOUND", "공지를 찾을 수 없습니다.");
        }
        return one;
    }

    private static void checkPeriod(News.Draft draft) {
        if (draft.endsAt() != null && !draft.endsAt().isAfter(draft.startsAt())) {
            throw BookingException.invalid("NEWS_PERIOD", "내리는 때는 올리는 때보다 뒤여야 합니다.");
        }
    }

    /** 고친 직원은 바로 확인할 수 있어야 한다. 다른 서버의 손님은 10초 안에 본다. */
    private void forget() {
        shown = new Shared<>(FRESH, () -> news.shown(LocalDateTime.now(clock), MOST));
    }
}
