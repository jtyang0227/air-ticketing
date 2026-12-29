package study.air.sale;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import study.air.common.BookingException;

/** 특가 대기열. 순서는 Redis에 있고, 기다리는 사람은 Oracle을 건드리지 않는다. */
@Component
public class WaitingLine {
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STEP = new DefaultRedisScript<>() {{
        setLocation(new ClassPathResource("redis/line.lua"));
        setResultType(List.class);
    }};

    private final StringRedisTemplate redis;
    private final SaleProperties settings;

    public WaitingLine(StringRedisTemplate redis, SaleProperties settings) {
        this.redis = redis;
        this.settings = settings;
    }

    public Place enter(Sale sale) {
        return step(sale, UUID.randomUUID().toString(), true);
    }

    public Place look(Sale sale, String token) {
        return step(sale, token, false);
    }

    private Place step(Sale sale, String token, boolean entering) {
        List<?> r = guard(() -> redis.execute(STEP,
                List.of(key(sale.id(), "number"), key(sale.id(), "waiting"), key(sale.id(), "seen"), key(sale.id(), "inside")),
                token, "" + sale.admitLimit(), "" + settings.stay().toMillis(), "" + settings.gone().toMillis(), entering ? "1" : "0"));
        long number = (Long) r.get(1);
        return switch (r.get(0).toString()) {
            case "READY" -> Place.of(token, Place.Status.READY, number);
            case "WAITING" -> Place.waiting(token, number, entering);
            default -> Place.of(token, Place.Status.GONE, 0);
        };
    }

    /** 입장한 사람이 예약을 시작한다. 같은 표로 동시에 두 번 예약하지 못하게 한 건씩만 통과시킨다. */
    public boolean startBooking(long saleId, String token) {
        return guard(() -> {
            Double out = redis.opsForZSet().score(key(saleId, "inside"), token);
            return out != null && out > System.currentTimeMillis()
                    && Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(saleId, "booking:" + token), "1", Duration.ofSeconds(30)));
        });
    }

    /** 예약을 마쳤으면 자리를 비워 다음 사람을 들이고, 실패했으면 표를 그대로 두어 다른 편을 고르게 한다. */
    public void endBooking(long saleId, String token, boolean booked) {
        guard(() -> {
            if (booked) {
                redis.opsForZSet().remove(key(saleId, "inside"), token);
            }
            return redis.delete(key(saleId, "booking:" + token));
        });
    }

    private static String key(long saleId, String name) {
        return "sale:{" + saleId + "}:" + name;
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (DataAccessException e) {
            throw BookingException.unavailable("LINE_DOWN", "특가 대기열을 잠시 쓸 수 없습니다. 일반 예약은 그대로 할 수 있습니다.");
        }
    }
}
