package study.air.sale;

/**
 * 대기열에서 내 자리.
 *
 * @param ahead       내 앞에 있는 사람 수
 * @param nextLookMs  다음에 물어볼 때까지 기다릴 시간
 * @param stayMs      입장했을 때 예약을 마칠 수 있는 남은 시간
 */
public record Place(String token, Status status, long ahead, long nextLookMs, long stayMs) {
    public enum Status { WAITING, READY, SOLD_OUT, GONE }

    static Place waiting(String token, long ahead, boolean entering) {
        // 막 열렸을 때는 금방 매진될 수 있어 누구나 1초 뒤에 한 번 더 묻고, 그다음부터는 뒤쪽일수록 가끔 묻는다.
        long next = entering || ahead < 100 ? 1000 : ahead < 1000 ? 2000 : 4000;
        return new Place(token, Status.WAITING, ahead, next, 0);
    }

    /** 들어온 사람도 2초마다 묻는다. 소식이 없으면 창을 닫은 것으로 보고 자리를 다음 사람에게 준다. */
    static Place ready(String token, long stayMs) {
        return new Place(token, Status.READY, 0, 2000, stayMs);
    }

    static Place of(String token, Status status) {
        return new Place(token, status, 0, 0, 0);
    }
}
