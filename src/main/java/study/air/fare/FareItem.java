package study.air.fare;

/** 저장하는 값 한 줄. 승객 한 명이 한 구간에 내는 운임, 세금, 수수료 가운데 하나다. */
public record FareItem(int passengerNo, int segmentNo, String code, Kind kind, long amount, boolean refundable) {
    public enum Kind {
        FARE, TAX, FEE
    }

    /** 변경 수수료. 나머지 번호는 surcharge 표에 있다. */
    public static final String CHANGE_FEE = "CP";
    /** 공항시설사용료. 손님에게 받아 공항에 내는 돈이라 우리 매출이 아니다. */
    public static final String AIRPORT_FEE = "BP";

    public static long total(Iterable<FareItem> items) {
        long total = 0;
        for (FareItem item : items) {
            total += item.amount();
        }
        return total;
    }
}
