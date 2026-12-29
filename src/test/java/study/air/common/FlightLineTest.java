package study.air.common;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class FlightLineTest {
    private final ExecutorService guests = Executors.newVirtualThreadPerTaskExecutor();

    @Test
    void 한_편에는_둘씩만_들어가고_나머지는_기다리다_물러난다() throws Exception {
        FlightLine line = new FlightLine(Duration.ofMillis(300));
        CountDownLatch open = new CountDownLatch(1);
        List<Future<String>> inside = List.of(enter(line, open), enter(line, open));
        Thread.sleep(100);

        assertBusy(() -> line.through(List.of(7L), () -> "들어감"));
        assertThat(line.<String>through(List.of(8L), () -> "들어감")).as("다른 편은 기다리지 않는다").isEqualTo("들어감");
        open.countDown();
        for (Future<String> guest : inside) {
            assertThat(guest.get(1, SECONDS)).isEqualTo("들어감");
        }
        assertThat(line.<String>through(List.of(7L), () -> "들어감")).isEqualTo("들어감");
    }

    @Test
    void 한_편에_1000명이_서_있으면_더_서지_않고_바로_물러난다() throws Exception {
        FlightLine line = new FlightLine();
        CountDownLatch open = new CountDownLatch(1);
        List<Future<String>> waiting = new ArrayList<>();
        for (int i = 0; i < 1_002; i++) {
            waiting.add(enter(line, open));
        }
        Thread.sleep(300);

        long before = System.nanoTime();
        assertBusy(() -> line.through(List.of(7L), () -> "들어감"));
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(1));
        open.countDown();
        for (Future<String> guest : waiting) {
            assertThat(guest.get(5, SECONDS)).isEqualTo("들어감");
        }
    }

    @Test
    void 두_편을_함께_잡는_손님이_엇갈려도_서로를_기다리며_멈추지_않고_실패한_손님의_자리도_돌아온다() throws Exception {
        FlightLine line = new FlightLine();
        AtomicInteger done = new AtomicInteger();
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            List<Long> flights = i % 2 == 0 ? List.of(1L, 2L) : List.of(2L, 1L, 1L);
            boolean fails = i % 10 == 0;
            all.add(guests.submit(() -> {
                try {
                    line.through(flights, () -> {
                        Thread.yield();
                        done.incrementAndGet();
                        if (fails) {
                            throw new IllegalStateException("좌석 없음");
                        }
                        return null;
                    });
                } catch (IllegalStateException | BookingException e) {
                    // 줄이 길면 물러나는 손님도 있다
                }
            }));
        }
        for (Future<?> guest : all) {
            guest.get(5, SECONDS);
        }
        assertThat(done.get()).isPositive();
        assertThat(line.<String>through(List.of(1L, 2L), () -> "들어감")).isEqualTo("들어감");
    }

    private Future<String> enter(FlightLine line, CountDownLatch open) {
        return guests.submit(() -> line.through(List.of(7L), () -> {
            try {
                open.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "들어감";
        }));
    }

    private static void assertBusy(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo("BUSY"));
    }
}
