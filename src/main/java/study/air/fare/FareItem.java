package study.air.fare;

import java.util.List;

/** 저장하는 값 한 줄. 승객 한 명이 한 구간에 내는 운임, 세금, 수수료 가운데 하나다. */
public record FareItem(int passengerNo, int segmentNo, String code, Kind kind, long amount, boolean refundable) {
    public enum Kind {
        FARE, TAX, FEE
    }

    /** 변경 수수료. 아래에 없는 번호는 surcharge 표에 있다. */
    public static final String CHANGE_FEE = "CP";
    /** 공항시설사용료. 손님에게 받아 공항에 내는 돈이라 우리 매출이 아니다. */
    public static final String AIRPORT_FEE = "BP";
    /** 따로 산 위탁 수하물과 자리. 한 승객이 한 구간에 여러 번 샀으면 더해서 한 줄로 적는다. */
    public static final String BAG = "XB";
    public static final String SEAT = "ST";

    public boolean extra() {
        return code.equals(BAG) || code.equals(SEAT);
    }

    /** 이 구간의 산 자리를 뺀 것. 편을 바꾸면 옛 편의 자리는 쓸 수 없어 돌려준다. */
    static List<FareItem> withoutSeat(List<FareItem> items, int segmentNo) {
        return items.stream().filter(i -> i.segmentNo != segmentNo || !i.code.equals(SEAT)).toList();
    }

    public static long total(Iterable<FareItem> items) {
        long total = 0;
        for (FareItem item : items) {
            total += item.amount();
        }
        return total;
    }
}
