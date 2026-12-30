package study.air.news;

import java.time.LocalDateTime;

/** 홈페이지 공지 하나. endsAt이 비어 있으면 직원이 내릴 때까지 보인다. */
record News(long id, Kind kind, String title, String body, LocalDateTime startsAt, LocalDateTime endsAt, boolean pinned, int version) {
    /** 운항, 운임, 특가, 안내. */
    enum Kind {
        FLIGHT, FARE, SALE, GUIDE
    }

    /** 손님에게 주는 것. 언제 내릴지는 직원만 안다. */
    record Shown(long id, Kind kind, String title, String body, LocalDateTime startsAt, boolean pinned) {
    }

    /** 직원이 쓴 글. */
    record Draft(Kind kind, String title, String body, LocalDateTime startsAt, LocalDateTime endsAt, boolean pinned) {
    }

    boolean ended(LocalDateTime now) {
        return endsAt != null && !now.isBefore(endsAt);
    }
}
