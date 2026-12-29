package study.air.common;

import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

/** 여러 사람이 함께 보는 값. 낡으면 한 명만 다시 읽고, 그동안 나머지는 조금 전 값을 본다. */
public final class Shared<T> {
    private record Value<T>(T value, long at) {
    }

    private final Supplier<T> reader;
    private final long fresh;
    private final ReentrantLock reading = new ReentrantLock();
    private volatile Value<T> last;

    public Shared(Duration fresh, Supplier<T> reader) {
        this.fresh = fresh.toNanos();
        this.reader = reader;
    }

    public T get() {
        Value<T> seen = last;
        if (seen != null && System.nanoTime() - seen.at < fresh) {
            return seen.value;
        }
        if (seen == null) {
            reading.lock();
        } else if (!reading.tryLock()) {
            return seen.value;
        }
        try {
            if (last == seen) {
                last = new Value<>(reader.get(), System.nanoTime());
            }
            return last.value;
        } catch (DataAccessException e) {
            if (seen == null) {
                throw e;
            }
            LoggerFactory.getLogger(Shared.class).warn("새 값을 읽지 못해 조금 전 값을 씁니다: {}", e.getMessage());
            return seen.value;
        } finally {
            reading.unlock();
        }
    }
}
