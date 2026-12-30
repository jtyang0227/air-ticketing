package study.air.cabin;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 비행기 한 대의 좌석 배치. 같은 기종이라도 배치가 다르면 code가 다르다.
 * rows는 앞에서부터이고 모양이 같은 줄끼리 묶었다. front와 rear는 첫 줄 앞과 마지막 줄 뒤에 있는 것이다.
 */
public record Cabin(String code, String aircraft, String front, String rear, List<Rows> rows) {
    /** 넓은 자리, 타는 문에서 가까워 먼저 내리는 자리, 비상구 옆, 나머지. */
    public enum Kind {
        WIDE, NEAR_DOOR, EXIT, PLAIN
    }

    /**
     * seats는 왼쪽 창가부터 적는다. 빈칸은 통로이고 점은 좌석이 없는 곳이다.
     * fixed는 등받이가 젖혀지지 않는 자리, noWindow는 창이 없는 창가 자리다.
     */
    public record Rows(int first, int last, String seats, Kind kind, String fixed, String noWindow) {
        public Rows {
            fixed = fixed == null ? "" : fixed;
            noWindow = noWindow == null ? "" : noWindow;
        }
    }

    /** place는 앞줄 왼쪽 창가부터 잰 자리다. 통로는 한 자리, 줄이 바뀌면 여러 자리만큼 떨어진 것으로 본다. */
    public record Seat(String no, Kind kind, int place) {
    }

    /** 앞줄 왼쪽 창가부터의 순서. */
    public List<Seat> seats() {
        List<Seat> seats = new ArrayList<>();
        int line = 0;   // 없는 줄 번호가 있어도 바로 앞뒤에 붙은 줄이라 번호로 재지 않는다
        for (Rows r : rows) {
            for (int row = r.first(); row <= r.last(); row++, line++) {
                for (int i = 0; i < r.seats().length(); i++) {
                    if (Character.isLetter(r.seats().charAt(i))) {
                        seats.add(new Seat(row + r.seats().substring(i, i + 1), r.kind(), line * 10 + i));
                    }
                }
            }
        }
        return seats;
    }

    @JsonProperty
    public int capacity() {
        return seats().size();
    }
}
