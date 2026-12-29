package study.air.boarding;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

import study.air.common.BookingException;

/** 좌석표. 기종마다의 표를 따로 두지 않고 정원으로 만든다. 한 줄에 여섯 명이 앉고, C와 D 사이가 통로다. */
record Cabin(int capacity) {
    private static final String LETTERS = "ABCDEF";

    /** 비상구 옆은 가운데 한 줄이다. */
    int exitRow() {
        return (capacity / LETTERS.length() + 1) / 2;
    }

    boolean exit(String seatNo) {
        return row(seatNo) == exitRow();
    }

    /** 앞줄 창가부터의 순서. */
    List<String> seats() {
        return IntStream.range(0, capacity).mapToObj(i -> "" + (i / LETTERS.length() + 1) + LETTERS.charAt(i % LETTERS.length())).toList();
    }

    /** 빈자리 가운데 일행이 가장 가까이 앉는 곳. 그런 곳이 여럿이면 앞쪽을 고른다. */
    static List<String> together(List<String> free, int people) {
        return IntStream.rangeClosed(0, free.size() - people).mapToObj(i -> free.subList(i, i + people))
                .min(Comparator.comparingInt(seats -> place(seats.getLast()) - place(seats.getFirst())))
                .orElseThrow(() -> BookingException.conflict("ONLY_EXIT_ROW", "비상구 옆자리만 남았습니다. 앉을 수 있는지 확인하고 좌석표에서 직접 골라 주세요."));
    }

    /** 떨어진 정도를 재려고 자리를 한 줄로 늘어놓은 것. 통로는 한 자리, 줄이 바뀌면 여러 자리만큼 떨어진 것으로 본다. */
    private static int place(String seatNo) {
        int column = LETTERS.indexOf(seatNo.charAt(seatNo.length() - 1));
        return row(seatNo) * 10 + column + column / 3;
    }

    private static int row(String seatNo) {
        return Integer.parseInt(seatNo.substring(0, seatNo.length() - 1));
    }
}
