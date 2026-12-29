package study.air.fare;

/** 환불(REFUND)이나 변경(REISSUE) 규정 한 줄. 출발까지 minDays일 이상 남았을 때 쓴다. 수수료 0원과 불가는 다르다. */
public record FareRule(String fareBasis, String category, int minDays, boolean allowed, long fee) {
    public static final String REFUND = "REFUND";
    public static final String REISSUE = "REISSUE";
}
