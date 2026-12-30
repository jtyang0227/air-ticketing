package study.air.sale;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final Logger log = LoggerFactory.getLogger(WaitingLine.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STEP = new DefaultRedisScript<>() {{
        setLocation(new ClassPathResource("redis/line.lua"));
        setResultType(List.class);
    }};

    private static final RedisScript<Long> BOOK = RedisScript.of(new ClassPathResource("redis/book.lua"), Long.class);
    private static final RedisScript<Long> WAITING = RedisScript.of(new ClassPathResource("redis/waiting.lua"), Long.class);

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
                List.of(key(sale.id(), "number"), key(sale.id(), "waiting"), key(sale.id(), "seen"), key(sale.id(), "inside"), key(sale.id(), "moved")),
                token, "" + sale.admitLimit(), "" + settings.stay().toMillis(), "" + settings.gone().toMillis(), entering ? "1" : "0"));
        long number = (Long) r.get(1);
        return switch (r.get(0).toString()) {
            case "READY" -> Place.ready(token, number);
            case "WAITING" -> Place.waiting(token, number, entering);
            default -> Place.of(token, Place.Status.GONE);
        };
    }

    /**
     * 입장한 사람이 예약을 시작한다. 같은 표로 동시에 두 번 예약하지 못하게 한 건씩만 통과시킨다.
     * 예약하다가 서버가 꺼지면 잠금이 30초 동안 남으므로, 같은 예약 키로 다시 온 사람은 들여보낸다. 그래도 예약은 DB의 키가 하나로 지킨다.
     */
    public boolean startBooking(long saleId, String token, String bookingKey) {
        String mine = bookingKey == null ? UUID.randomUUID().toString() : bookingKey;
        return guard(() -> redis.execute(BOOK, List.of(key(saleId, "inside"), key(saleId, "booking:" + token)), token, mine, "30")) == 1;
    }

    /**
     * 예약을 마쳤으면 자리를 비워 다음 사람을 들이고, 실패했으면 표를 그대로 두어 다른 편을 고르게 한다.
     * 이때 Redis가 끊겨도 이미 정해진 예약 결과를 오류로 바꾸지 않는다. 자리와 잠금은 시간이 지나면 저절로 비워진다.
     */
    public void endBooking(long saleId, String token, boolean booked) {
        try {
            if (booked) {
                redis.opsForZSet().remove(key(saleId, "inside"), token);
            }
            redis.delete(key(saleId, "booking:" + token));
        } catch (DataAccessException e) {
            log.warn("특가 {}에서 예약을 마친 자리를 비우지 못했습니다.", saleId, e);
        }
    }

    /** 지금 기다리는 손님의 수. 성능 화면에 보이는 값이라, 줄을 볼 수 없으면 0이라고 하고 넘어간다. */
    long waiting(long saleId) {
        try {
            return redis.execute(WAITING, List.of(key(saleId, "waiting"), key(saleId, "seen")), "" + settings.gone().toMillis());
        } catch (DataAccessException e) {
            return 0;
        }
    }

    private static String key(long saleId, String name) {
        return "sale:{" + saleId + "}:" + name;
    }

    private static <T> T guard(Supplier<T> call) {
        try {
            return call.get();
        } catch (DataAccessException e) {
            log.warn("특가 대기열을 쓸 수 없습니다: {}", e.getMessage());
            throw BookingException.unavailable("LINE_DOWN", "특가 대기열을 잠시 쓸 수 없습니다. 일반 예약은 그대로 할 수 있습니다.");
        }
    }
}
