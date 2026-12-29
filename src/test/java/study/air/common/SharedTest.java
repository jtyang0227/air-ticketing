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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

/** 모두 1초보다 낡지 않게 한 값이다. 시계는 시험이 돌린다. */
class SharedTest {
    private final AtomicLong now = new AtomicLong();
    private final AtomicInteger reads = new AtomicInteger();

    @Test
    void 처음에_여럿이_함께_와도_한_명만_읽고_모두_그_값을_본다() throws Exception {
        assertThat(together(20, shared(before -> slowly()))).containsOnly(1);
        assertThat(reads).hasValue(1);
    }

    @Test
    void 낡기_조금_전에_한_명이_새로_읽는_동안_다른_사람은_기다리지_않는다() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Shared<Integer> shared = shared(before -> {
            if (before != null) {
                reading.countDown();
                await(go);
            }
            return reads.incrementAndGet();
        });
        assertThat(shared.get()).isEqualTo(1);
        after(700);
        assertThat(shared.get()).as("아직 읽을 때가 아니다").isEqualTo(1);
        after(100);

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
    void 한가해서_낡아_버렸으면_함께_온_사람_모두_새_값을_기다린다() throws Exception {
        Shared<Integer> shared = shared(before -> slowly());
        shared.get();
        after(1_100);

        assertThat(together(20, shared)).containsOnly(2);
        assertThat(reads).hasValue(2);
    }

    @Test
    void 읽는_데_걸린_시간도_낡은_것으로_센다() {
        Shared<Integer> shared = shared(before -> {
            after(600);
            return reads.incrementAndGet();
        });
        assertThat(shared.get()).isEqualTo(1);
        after(200);

        assertThat(shared.get()).isEqualTo(2);
    }

    @Test
    void 오래전에_읽기_시작한_값은_기다려서_받았어도_다시_읽는다() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Shared<Integer> shared = shared(before -> {
            if (reads.get() == 1) {
                reading.countDown();
                await(go);
            }
            return reads.incrementAndGet();
        });
        shared.get();
        after(1_100);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> first = pool.submit(shared::get);
            await(reading);
            after(1_100);
            Future<Integer> second = pool.submit(shared::get);
            Thread.sleep(50);
            go.countDown();
            assertThat(first.get()).isEqualTo(2);
            assertThat(second.get()).isEqualTo(3);
        }
    }

    @Test
    void 데이터베이스가_답하지_않으면_끝없이_기다리지_않고_낡은_값을_본다() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Shared<Integer> shared = shared(before -> {
            if (before != null) {
                reading.countDown();
                await(go);
            }
            return reads.incrementAndGet();
        });
        shared.get();
        after(1_100);

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> stuck = pool.submit(shared::get);
            await(reading);
            assertThat(shared.get()).isEqualTo(1);
            go.countDown();
            assertThat(stuck.get()).isEqualTo(2);
        }
    }

    @Test
    void 읽지_못하면_조금_전_값을_쓰고_잠시_뒤에_다시_읽는다() {
        Shared<Integer> shared = shared(before -> {
            if (reads.incrementAndGet() == 2) {
                throw new QueryTimeoutException("느림");
            }
            return reads.get();
        });
        assertThat(shared.get()).isEqualTo(1);
        after(1_100);

        assertThat(shared.get()).isEqualTo(1);
        assertThat(shared.get()).isEqualTo(1);
        assertThat(reads).as("실패한 뒤 바로 다시 읽지 않는다").hasValue(2);
        after(1_100);
        assertThat(shared.get()).isEqualTo(3);
    }

    @Test
    void 한_번도_읽지_못했으면_오류를_그대로_알린다() {
        Shared<Integer> shared = shared(before -> {
            throw new QueryTimeoutException("느림");
        });

        assertThatThrownBy(shared::get).isInstanceOf(QueryTimeoutException.class);
    }

    private Shared<Integer> shared(UnaryOperator<Integer> reader) {
        return new Shared<>(Duration.ofSeconds(1), reader, now::get);
    }

    private void after(long ms) {
        now.addAndGet(Duration.ofMillis(ms).toNanos());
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
