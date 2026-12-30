package study.air.disruption;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import study.air.pnr.Pnr;
import study.air.ticket.TicketDesk;

/** 손님에게 보내는 문자의 글. */
final class Wording {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final String FREE = "다른 편으로 바꾸거나 모두 환불받으셔도 수수료가 없습니다.";

    private Wording() {
    }

    /** seatRefund는 미리 산 자리의 값이다. 새 편에는 그 자리가 없어 돌려준다. */
    static String moved(Disruption d, Pnr.Row row, Pnr.Segment lost, DisruptionMapper.Seat seat, long seatRefund) {
        return message(row, cancelled(d, lost) + " " + at(seat.leavesAt(), seat.flightNo()) + "으로 좌석을 옮겨 두었습니다. "
                + (seatRefund > 0 ? "미리 사신 자리 값 %,d원은 돌려드립니다. ".formatted(seatRefund) : "") + FREE);
    }

    static String choice(Disruption d, Pnr.Row row, Pnr.Segment lost) {
        return message(row, cancelled(d, lost) + " 하루 안에 뜨는 편에 빈자리가 없어 옮겨 드리지 못했습니다. 앞뒤 " + TicketDesk.WAIVED_DAYS
                + "일 안의 " + FREE);
    }

    static String closed(Disruption d, Pnr.Row row, Pnr.Segment lost) {
        return message(row, cancelled(d, lost) + (row.status() == Pnr.Status.HELD ? " 결제 전인 예약은 취소했고, 나간 돈은 없습니다." : " 대기 신청을 닫았습니다."));
    }

    static String late(Disruption d, Pnr.Row row, Pnr.Segment late, Pnr.Segment missed, boolean waived) {
        String when = late.delayMinutes() == 0 ? "이 원래 시각대로 출발합니다."
                : "이 " + d.reason().words() + " 때문에 " + length(late.delayMinutes()) + " 늦은 " + late.leavesAt().format(TIME) + "에 출발합니다.";
        return message(row, at(late.departureAt(), late.flightNo()) + when
                + (missed == null ? "" : " 이어지는 " + missed.flightNo() + "편은 타실 수 없습니다.") + (waived ? " " + FREE : ""));
    }

    private static String cancelled(Disruption d, Pnr.Segment lost) {
        return at(lost.departureAt(), lost.flightNo()) + "이 " + d.reason().words() + " 때문에 결항됐습니다.";
    }

    private static String at(LocalDateTime time, String flightNo) {
        return time.format(TIME) + " " + flightNo + "편";
    }

    private static String length(int minutes) {
        return minutes < 60 ? minutes + "분" : minutes / 60 + "시간" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + "분");
    }

    private static String message(Pnr.Row row, String body) {
        return "[ZX항공] " + body + " 예약번호 " + row.locator();
    }
}
