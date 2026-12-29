package study.air.common;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

/**
 * 여러 사람이 함께 보는 값. 누가 언제 보아도 fresh보다 낡지 않았다.
 * 낡기 조금 전에 온 한 명이 미리 새로 읽고, 그동안 다른 사람은 아직 낡지 않은 값을 본다. 그래서 사람이 몰리면 아무도 기다리지 않는다.
 * 한가해서 이미 낡아 버렸으면, 함께 온 사람들은 새 값을 기다린다.
 */
public final class Shared<T> {
    /** 이만큼 기다려도 읽지 못하면 낡은 값이라도 보여 준다. 데이터베이스가 느릴 때 기다리는 사람이 서버를 다 채우지 않게 한다. */
    private static final Duration PATIENCE = Duration.ofSeconds(1);

    /** at은 읽기 시작한 때다. 그때까지 커밋한 것은 모두 이 값에 들어 있다. */
    private record Value<T>(T value, long at) {
    }

    private final UnaryOperator<T> reader;
    private final LongSupplier clock;
    private final long fresh;
    private final ReentrantLock reading = new ReentrantLock();
    private volatile Value<T> last;

    public Shared(Duration fresh, Supplier<T> reader) {
        this(fresh, before -> reader.get());
    }

    /** reader는 앞서 읽은 값을 받아 새 값을 만든다. 처음이면 null을 받는다. */
    public Shared(Duration fresh, UnaryOperator<T> reader) {
        this(fresh, reader, System::nanoTime);
    }

    Shared(Duration fresh, UnaryOperator<T> reader, LongSupplier clock) {
        this.fresh = fresh.toNanos();
        this.reader = reader;
        this.clock = clock;
    }

    public T get() {
        long now = clock.getAsLong();
        if (!myTurn(now)) {
            return last.value;
        }
        try {
            if (last == null || soonOld(now - last.at)) {   // 기다리는 동안 다른 사람이 읽어 두었으면 그 값을 본다
                read();
            }
            return last.value;
        } finally {
            reading.unlock();
        }
    }

    /** 앞서 읽은 값에 기대지 않고 처음부터 다시 읽는다. */
    public void renew() {
        reading.lock();
        try {
            long began = clock.getAsLong();
            last = new Value<>(reader.apply(null), began);
        } finally {
            reading.unlock();
        }
    }

    /** 새로 읽어야 하면 읽을 차례를 잡는다. 지금 있는 값을 보면 되는 사람은 차례를 잡지 않는다. */
    private boolean myTurn(long now) {
        if (last == null) {
            reading.lock();
            return true;
        }
        long age = now - last.at;
        if (age < fresh) {
            return soonOld(age) && reading.tryLock();
        }
        try {
            return reading.tryLock(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean soonOld(long age) {
        return age >= fresh / 4 * 3;
    }

    private void read() {
        Value<T> before = last;
        long began = clock.getAsLong();
        try {
            last = new Value<>(reader.apply(before == null ? null : before.value), began);
        } catch (DataAccessException e) {
            if (before == null) {
                throw e;
            }
            LoggerFactory.getLogger(Shared.class).warn("새 값을 읽지 못해 조금 전 값을 씁니다: {}", e.getMessage());
            last = new Value<>(before.value, clock.getAsLong());   // 기다리던 사람마다 다시 읽어 보느라 줄이 길어지지 않게 한다
        }
    }
}
