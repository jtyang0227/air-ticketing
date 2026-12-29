package study.air.disruption;

import java.time.LocalDateTime;

/** 결항이나 지연을 알린 기록 한 줄. */
public record Disruption(long id, long flightId, Kind kind, Reason reason, int delayMinutes, LocalDateTime announcedAt) {
    public enum Kind {
        CANCEL, DELAY
    }

    public enum Reason {
        WEATHER("날씨"), AIRPORT("공항 사정"), CONNECTION("비행기 연결 문제"), MAINTENANCE("비행기 점검"), AIRLINE("항공사 사정");

        private final String words;

        Reason(String words) {
            this.words = words;
        }

        String words() {
            return words;
        }
    }

    /** 예약 하나를 어떻게 했는지: 다른 편으로 옮김, 손님이 고르기를 기다림, 예약을 닫음, 늦어지는 시각을 알림. */
    enum Outcome {
        MOVED, CHOICE, CLOSED, TOLD
    }
}
