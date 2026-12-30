package study.air.watch;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

/**
 * 이 서버가 지난 5분 동안 한 일. 1초마다 한 자리에 모으고, 5분이 지난 자리는 새로 쓴다.
 * 요청마다 부르므로 잠그지 않고 세며, 데이터베이스에는 아무것도 적지 않는다.
 */
@Component
class Watch {
    static final int WINDOW = 300;
    private static final int KINDS = Kind.values().length, STATEMENTS = 10;

    /** 1초마다 값이 하나씩 있다. 요청이 없던 1초의 걸린 시간은 null이다. */
    record Seconds(List<Integer> requests, List<Integer> failed, List<Double> median, List<Double> slow, List<Integer> active, List<Integer> pending, List<Integer> waiting) {
    }

    /** median은 절반이, slow는 100건 가운데 95건이 이 시간(ms) 안에 끝났다는 뜻이다. */
    record Requests(Kind kind, long requests, long failed, Double median, Double slow) {
    }

    /** file은 그 SQL이 적힌 파일이다. src/main 아래의 길로 준다. */
    record Statement(String name, String file, long count, double mean, double max) {
    }

    /** 바깥 회사가 답하기까지 걸린 시간. lost는 끝내 답을 받지 못한 수다. */
    record Company(String name, long calls, long lost, Double median, Double slow) {
    }

    /** until은 마지막 1초가 끝난 때다. all에는 갈래를 나누지 않은 수가 있다. */
    record Report(LocalDateTime until, Seconds seconds, Requests all, List<Requests> kinds, List<Company> outside, List<Statement> statements) {
    }

    private static final class Sql {
        private long count, total, max;

        synchronized void add(long nanos) {
            count++;
            total += nanos;
            max = Math.max(max, nanos);
        }

        synchronized void addTo(Sql other) {
            other.count += count;
            other.total += total;
            other.max = Math.max(other.max, max);
        }
    }

    private static final class Calls {
        final AtomicIntegerArray times = new AtomicIntegerArray(Times.BINS);
        final AtomicInteger lost = new AtomicInteger();
    }

    private static final class Second {
        final long at;
        final AtomicIntegerArray times = new AtomicIntegerArray(KINDS * Times.BINS), failed = new AtomicIntegerArray(KINDS);
        final Map<String, Sql> sql = new ConcurrentHashMap<>();
        final Map<String, Calls> outside = new ConcurrentHashMap<>();
        volatile int active, pending, waiting;

        Second(long at) {
            this.at = at;
        }

        int sum(int bin) {
            int sum = 0;
            for (int k = 0; k < KINDS; k++) {
                sum += times.get(k * Times.BINS + bin);
            }
            return sum;
        }
    }

    /** 이 스레드가 바깥 회사를 기다린 시간을 모두 더한 것. 손님마다 스레드가 하나라서, 요청 앞뒤의 차이가 그 요청이 기다린 시간이다. */
    private static final ThreadLocal<Long> AWAY = ThreadLocal.withInitial(() -> 0L);

    private final AtomicReferenceArray<Second> ring = new AtomicReferenceArray<>(WINDOW + 1);   // 하나는 지금 세고 있는 1초다
    private final Clock clock;

    Watch(Clock clock) {
        this.clock = clock;
    }

    void answered(Kind kind, long nanos, boolean failed) {
        Second now = now();
        now.times.incrementAndGet(kind.ordinal() * Times.BINS + Times.bin(nanos));
        if (failed) {
            now.failed.incrementAndGet(kind.ordinal());
        }
    }

    static long away() {
        return AWAY.get();
    }

    void waited(String company, long nanos, boolean answered) {
        AWAY.set(AWAY.get() + nanos);
        Calls calls = now().outside.computeIfAbsent(company, name -> new Calls());
        calls.times.incrementAndGet(Times.bin(nanos));
        if (!answered) {
            calls.lost.incrementAndGet();
        }
    }

    /** statement는 매퍼의 이름을 모두 적은 것이다(study.air.pnr.PnrMapper.find). */
    void ran(String statement, long nanos) {
        now().sql.computeIfAbsent(statement, name -> new Sql()).add(nanos);
    }

    /** 0.1초마다 한 스레드가 부른다. 1초 가운데 가장 붐빈 때를 남긴다. */
    void connections(int active, int pending) {
        Second now = now();
        now.active = Math.max(now.active, active);
        now.pending = Math.max(now.pending, pending);
    }

    void waiting(int guests) {
        now().waiting = guests;
    }

    private Second now() {
        long at = clock.instant().getEpochSecond();
        int place = (int) (at % ring.length());
        Second found = ring.get(place);
        return found != null && found.at == at ? found : ring.updateAndGet(place, old -> old != null && old.at == at ? old : new Second(at));
    }

    /** 아직 끝나지 않은 지금의 1초는 빼고 본다. */
    Report report() {
        long end = clock.instant().getEpochSecond();
        List<Second> all = new ArrayList<>();
        Map<String, Sql> sql = new HashMap<>();
        for (long at = end - WINDOW; at < end; at++) {
            Second s = ring.get((int) (at % ring.length()));
            Second kept = s != null && s.at == at ? s : new Second(at);
            all.add(kept);
            kept.sql.forEach((name, one) -> one.addTo(sql.computeIfAbsent(name, n -> new Sql())));
        }
        Seconds seconds = new Seconds(each(all, s -> count(s::sum, Times.BINS)), each(all, s -> count(s.failed::get, KINDS)),
                each(all, s -> Times.within(0.5, s::sum)), each(all, s -> Times.within(0.95, s::sum)),
                each(all, s -> s.active), each(all, s -> s.pending), each(all, s -> s.waiting));
        List<Requests> kinds = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            int from = kind.ordinal() * Times.BINS;
            int[] times = add(bin -> all.stream().mapToInt(s -> s.times.get(from + bin)).sum());
            if (count(times) > 0) {
                kinds.add(requests(kind, times, all.stream().mapToLong(s -> s.failed.get(kind.ordinal())).sum()));
            }
        }
        List<Company> outside = new ArrayList<>();
        for (String name : new TreeSet<>(all.stream().flatMap(s -> s.outside.keySet().stream()).toList())) {
            List<Calls> calls = all.stream().map(s -> s.outside.get(name)).filter(Objects::nonNull).toList();
            int[] times = add(bin -> calls.stream().mapToInt(c -> c.times.get(bin)).sum());
            outside.add(new Company(name, count(times), calls.stream().mapToLong(c -> c.lost.get()).sum(), within(0.5, times), within(0.95, times)));
        }
        List<Statement> statements = sql.entrySet().stream().sorted(Comparator.comparingLong((Map.Entry<String, Sql> e) -> -e.getValue().total)).limit(STATEMENTS)
                .map(e -> statement(e.getKey(), e.getValue())).toList();
        return new Report(LocalDateTime.now(clock).withNano(0), seconds, requests(null, add(bin -> all.stream().mapToInt(s -> s.sum(bin)).sum()), kinds.stream().mapToLong(Requests::failed).sum()),
                kinds, outside, statements);
    }

    /** SQL은 매퍼와 이름이 같은 XML에 있다. 그런 XML이 없으면 짧아서 인터페이스에 바로 적은 것이다. */
    private static Statement statement(String id, Sql sql) {
        String mapper = id.substring(0, id.lastIndexOf('.')), xml = "mapper/" + mapper.substring(mapper.lastIndexOf('.') + 1) + ".xml";
        return new Statement(id.substring(mapper.lastIndexOf('.') + 1).replace('$', '.'),
                Watch.class.getResource("/" + xml) != null ? "resources/" + xml : "java/" + mapper.replaceFirst("\\$.*", "").replace('.', '/') + ".java",
                sql.count, ms(sql.total / (double) sql.count), ms(sql.max));
    }

    private static Requests requests(Kind kind, int[] times, long failed) {
        return new Requests(kind, count(times), failed, within(0.5, times), within(0.95, times));
    }

    /** 1초마다 나누어 센 칸을 칸끼리 더한다. */
    private static int[] add(IntUnaryOperator bin) {
        int[] times = new int[Times.BINS];
        Arrays.setAll(times, bin);
        return times;
    }

    private static int count(int[] times) {
        return Arrays.stream(times).sum();
    }

    private static Double within(double share, int[] times) {
        return Times.within(share, bin -> times[bin]);
    }

    private static int count(IntUnaryOperator counts, int size) {
        return IntStream.range(0, size).map(counts).sum();
    }

    private static double ms(double nanos) {
        return Math.round(nanos / 1e5) / 10.0;
    }

    private static <T> List<T> each(List<Second> seconds, Function<Second, T> value) {
        List<T> values = new ArrayList<>(seconds.size());
        seconds.forEach(s -> values.add(value.apply(s)));
        return values;
    }
}
