package study.air.desk;

import java.time.LocalDateTime;
import java.util.List;

/** 예약 하나에 있었던 일을 시간 순서로 적은 글. 표마다 남겨 둔 기록을 모아 만들 뿐, 이력을 따로 적는 표는 없다. */
final class History {
    record Event(LocalDateTime at, String text) {
    }

    private History() {
    }

    static List<Event> of(List<DeskMapper.Trace> traces) {
        return traces.stream().map(t -> new Event(t.happenedAt(), text(t))).toList();
    }

    private static String text(DeskMapper.Trace t) {
        return switch (t.what()) {
            case "BOOKED" -> "예약이 만들어졌습니다.";
            case "PRICED" -> won(t.amount()) + "으로 값을 매겨 적어 두었습니다.";
            case "PAID" -> switch (t.state()) {
                case "DONE" -> "카드(끝 번호 " + t.note() + ")로 " + won(t.amount()) + "을 받았습니다.";
                case "FAILED" -> "카드 결제 " + won(t.amount()) + "이 되지 않았습니다. " + t.note();
                default -> "카드 결제 " + won(t.amount()) + "의 결과를 기다리고 있습니다.";
            };
            case "RETURNED" -> t.state().equals("DONE") ? "카드(끝 번호 " + t.note() + ")로 " + won(t.amount()) + "을 돌려주었습니다."
                    : won(t.amount()) + "을 돌려주라고 결제 회사에 알렸고, 답을 기다리고 있습니다.";
            case "TICKETS" -> "항공권 " + t.amount() + "장" + (t.kind().equals("NEW") ? "이 나왔습니다." : "을 새 번호로 다시 냈습니다.");
            case "EXTRAS" -> (t.kind().equals("SOLD") ? "부가서비스를 샀습니다. " : "부가서비스를 되돌렸습니다. ") + t.note() + ".";
            case "NOTICE" -> switch (t.state()) {
                case "SENT" -> "문자를 보냈습니다. ";
                case "WAITING" -> "보낼 문자를 적어 두었습니다. ";
                default -> "보내기 전에 새 소식이 생겨 버린 문자입니다. ";
            } + t.note();
            case "CHECKED_IN" -> t.note() + "편 탑승 수속을 " + t.amount() + "명이 마쳤습니다.";
            case "BOARDED" -> t.note() + "편에 " + t.amount() + "명이 탔습니다.";
            case "WORK" -> "직원이 볼 일로 올렸습니다. " + t.note();
            case "CLOSED" -> switch (t.kind()) {
                case "REQUEST" -> "손님이 취소했습니다.";
                case "TIME_LIMIT" -> "시한까지 결제하지 않아 취소했습니다.";
                case "VOID" -> "항공권을 무효로 하고 예약을 닫았습니다.";
                case "REFUND" -> "항공권을 환불하고 예약을 닫았습니다.";
                default -> "타실 편이 결항돼 예약을 닫았습니다.";
            };
            default -> throw new IllegalArgumentException(t.what());
        };
    }

    private static String won(long amount) {
        return "%,d원".formatted(amount);
    }
}
