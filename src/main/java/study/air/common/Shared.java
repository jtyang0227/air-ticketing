package study.air.common;

import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

/** 여러 사람이 함께 보는 값. 낡으면 한 명만 다시 읽고, 그동안 나머지는 조금 전 값을 본다. */
public final class Shared<T> {
    /** 한동안 아무도 보지 않아 이보다 더 낡은 값은 조금 전 값이라고 할 수 없다. 그때는 모두 새 값을 기다린다. */
    private static final int TOO_OLD = 10;

    private record Value<T>(T value, long at) {
    }

    private final UnaryOperator<T> reader;
    private final long fresh;
    private final ReentrantLock reading = new ReentrantLock();
    private volatile Value<T> last;

    public Shared(Duration fresh, Supplier<T> reader) {
        this(fresh, before -> reader.get());
    }

    /** reader는 앞서 읽은 값을 받아 새 값을 만든다. 처음이면 null을 받는다. */
    public Shared(Duration fresh, UnaryOperator<T> reader) {
        this.fresh = fresh.toNanos();
        this.reader = reader;
    }

    public T get() {
        Value<T> seen = last;
        long age = seen == null ? Long.MAX_VALUE : System.nanoTime() - seen.at;
        if (age < fresh) {
            return seen.value;
        }
        if (age > TOO_OLD * fresh) {
            reading.lock();
        } else if (!reading.tryLock()) {
            return seen.value;
        }
        try {
            if (last == seen) {
                last = new Value<>(reader.apply(seen == null ? null : seen.value), System.nanoTime());
            }
            return last.value;
        } catch (DataAccessException e) {
            if (seen == null) {
                throw e;
            }
            LoggerFactory.getLogger(Shared.class).warn("새 값을 읽지 못해 조금 전 값을 씁니다: {}", e.getMessage());
            last = new Value<>(seen.value, System.nanoTime());   // 기다리던 사람마다 다시 읽어 보느라 줄이 길어지지 않게 한다
            return seen.value;
        } finally {
            reading.unlock();
        }
    }

    /** 앞서 읽은 값에 기대지 않고 처음부터 다시 읽는다. 읽는 동안에도 다른 사람은 조금 전 값을 본다. */
    public void renew() {
        reading.lock();
        try {
            last = new Value<>(reader.apply(null), System.nanoTime());
        } finally {
            reading.unlock();
        }
    }
}
