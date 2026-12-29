package study.air.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

class SharedTest {
    private final AtomicInteger reads = new AtomicInteger();

    @Test
    void 처음에_여럿이_함께_와도_한_명만_읽고_모두_그_값을_본다() throws Exception {
        Shared<Integer> shared = new Shared<>(Duration.ofMinutes(1), this::slowly);

        assertThat(together(20, shared)).containsOnly(1);
        assertThat(reads).hasValue(1);
    }

    @Test
    void 새_값을_읽는_동안_다른_사람은_기다리지_않고_조금_전_값을_본다() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Shared<Integer> shared = new Shared<>(Duration.ofMillis(200), before -> {
            if (before != null) {
                reading.countDown();
                await(go);
            }
            return reads.incrementAndGet();
        });
        assertThat(shared.get()).isEqualTo(1);
        Thread.sleep(250);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> reader = pool.submit(shared::get);
            await(reading);
            assertThat(shared.get()).isEqualTo(1);
            go.countDown();
            assertThat(reader.get()).isEqualTo(2);
        }
        assertThat(shared.get()).isEqualTo(2);
    }

    @Test
    void 한동안_아무도_보지_않았으면_모두_새_값을_기다린다() throws Exception {
        Shared<Integer> shared = new Shared<>(Duration.ofMillis(10), this::slowly);
        shared.get();
        Thread.sleep(200);

        assertThat(together(20, shared)).containsOnly(2);
    }

    @Test
    void 읽지_못하면_조금_전_값을_쓰고_잠시_뒤에_다시_읽는다() throws Exception {
        Shared<Integer> shared = new Shared<>(Duration.ofMillis(200), () -> {
            if (reads.incrementAndGet() == 2) {
                throw new QueryTimeoutException("느림");
            }
            return reads.get();
        });
        assertThat(shared.get()).isEqualTo(1);
        Thread.sleep(250);

        assertThat(shared.get()).isEqualTo(1);
        assertThat(shared.get()).isEqualTo(1);
        assertThat(reads).as("실패한 뒤 바로 다시 읽지 않는다").hasValue(2);
        Thread.sleep(250);
        assertThat(shared.get()).isEqualTo(3);
    }

    @Test
    void 한_번도_읽지_못했으면_오류를_그대로_알린다() {
        Shared<Integer> shared = new Shared<>(Duration.ofMinutes(1), () -> {
            throw new QueryTimeoutException("느림");
        });

        assertThatThrownBy(shared::get).isInstanceOf(QueryTimeoutException.class);
    }

    private int slowly() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return reads.incrementAndGet();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Integer> together(int people, Shared<Integer> shared) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> seen = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < people; i++) {
                seen.add(pool.submit(() -> {
                    start.await();
                    return shared.get();
                }));
            }
            start.countDown();
        }
        List<Integer> values = new ArrayList<>();
        for (var one : seen) {
            values.add(one.get());
        }
        return values;
    }
}
