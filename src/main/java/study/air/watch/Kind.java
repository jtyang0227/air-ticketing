package study.air.watch;

import java.util.List;

/** 성능 화면에서 요청을 나누어 보는 갈래. */
enum Kind {
    SEARCH, LINE, BOOK, PAY, BOARD, DESK, AIR;

    private static final List<String> MONEY = List.of("/payment", "/extras", "/void", "/refund", "/reissue");

    /** 연습 기능과 성능 화면이 스스로 보내는 요청은 세지 않는다. 그럴 때는 null이다. */
    static Kind of(String method, String path) {
        if (!path.startsWith("/api/") || path.startsWith("/api/practice/") || path.equals("/api/desk/watch")) {
            return null;
        }
        return switch (path.substring(5).split("/", 2)[0]) {
            case "sales" -> LINE;
            case "pnrs" -> path.contains("/check-in") || path.endsWith("/seats") || path.endsWith("/passes") ? BOARD
                    : method.equals("POST") && (path.contains("/extras/") || MONEY.stream().anyMatch(path::endsWith)) ? PAY : BOOK;
            case "gates" -> BOARD;
            case "staff", "desk", "operations", "settlements", "work" -> DESK;
            case "agent" -> AIR;
            default -> SEARCH;
        };
    }
}
