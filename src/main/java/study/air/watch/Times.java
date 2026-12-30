package study.air.watch;

import java.util.function.IntUnaryOperator;

/**
 * 걸린 시간을 하나하나 적어 두지 않고 칸에 나누어 센다. 칸은 0.1ms에서 시작해 10%씩 넓어지므로, 몇 건을 세든 자리는 같고 답은 많아야 10% 크게 나온다.
 */
final class Times {
    static final int BINS = 145;   // 마지막 칸은 90초가 넘는다
    private static final double FIRST = 0.1, STEP = Math.log(1.1);

    private Times() {
    }

    static int bin(long nanos) {
        double ms = nanos / 1e6;
        return ms <= FIRST ? 0 : Math.min(BINS - 1, (int) Math.ceil(Math.log(ms / FIRST) / STEP));
    }

    /** 짧은 것부터 세어 share만큼이 이 시간 안에 끝났다. 한 건도 없으면 null이다. */
    static Double within(double share, IntUnaryOperator counts) {
        long all = 0;
        for (int i = 0; i < BINS; i++) {
            all += counts.applyAsInt(i);
        }
        long wanted = (long) Math.ceil(all * share), seen = 0;
        for (int i = 0; i < BINS && all > 0; i++) {
            seen += counts.applyAsInt(i);
            if (seen >= wanted) {
                return Math.round(FIRST * Math.exp(STEP * i) * 10) / 10.0;
            }
        }
        return null;
    }
}
