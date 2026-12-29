package study.air.common;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/**
 * 같은 편을 잠글 손님이 서버 안에서 먼저 서는 줄.
 * 기다리는 손님마다 데이터베이스 연결을 하나씩 쥐고 있으면, 한 편이 막혔을 때 연결이 바닥나 그 편과 상관없는 손님까지 멈춘다.
 * 그래서 편마다 둘씩만 데이터베이스로 보내고 나머지는 연결 없이 기다린다.
 * 좌석을 지키는 것은 이 줄이 아니라 데이터베이스의 잠금이다. 다른 서버로 온 손님은 이 줄에 서지 않는다.
 */
@Component
public class FlightLine {
    /** 한 명이 잠그고 일하는 동안 한 명은 바로 이어받으려고 기다린다. */
    private static final int AT_ONCE = 2;
    /** 앞에 이만큼 서 있으면 바로 돌려보낸다. 한 편의 손님이 서버의 접속(8,192개)을 다 차지하지 않게 한다. */
    private static final int WAITING = 1_000;

    /** 번호가 1,024만큼 떨어진 편끼리는 한 줄을 함께 쓴다. 조금 더 기다릴 뿐 틀리지는 않는다. */
    private final List<Semaphore> lines = Stream.generate(() -> new Semaphore(AT_ONCE, true)).limit(1024).toList();
    private final Duration patience;

    public FlightLine() {
        this(Duration.ofSeconds(10));
    }

    FlightLine(Duration patience) {
        this.patience = patience;
    }

    /** 데이터베이스 트랜잭션을 시작하기 전에 부른다. 여러 편이면 누구나 같은 순서로 줄을 서서 서로를 기다리지 않는다. */
    public <T> T through(Collection<Long> flightIds, Supplier<T> work) {
        List<Semaphore> mine = flightIds.stream().map(id -> Math.floorMod(id, lines.size())).distinct().sorted().map(lines::get).toList();
        long until = System.nanoTime() + patience.toNanos();
        int passed = 0;
        try {
            for (Semaphore line : mine) {
                if (line.getQueueLength() >= WAITING || !line.tryAcquire(until - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                    throw busy();
                }
                passed++;
            }
            return work.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy();
        } finally {
            mine.subList(0, passed).forEach(Semaphore::release);
        }
    }

    private static BookingException busy() {
        return BookingException.unavailable("BUSY", "이 편에 손님이 몰려 지금은 처리하지 못했습니다. 잠시 뒤에 다시 눌러 주세요.");
    }
}
