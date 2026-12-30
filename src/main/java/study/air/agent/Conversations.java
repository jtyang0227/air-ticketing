package study.air.agent;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import study.air.common.BookingException;
import study.air.pnr.BookingRequest;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** 진행 중인 대화를 Redis에 한 시간 동안 둔다. 어느 서버로 요청이 가도 이어진다. */
@Component
class Conversations {
    /**
     * 승객의 이름과 연락처는 우리 서버에만 있고, 제미나이와 주고받는 contents에는 들어가지 않는다.
     *
     * @param bookings 손님이 화면에서 예약번호와 성으로 연 예약(예약번호, 성). 에이전트는 이 예약만 볼 수 있다.
     */
    record Conversation(String id, ArrayNode contents, Travellers travellers, Map<String, String> bookings) {
        Conversation with(Travellers next) {
            return new Conversation(id, contents, next, bookings);
        }

        String lastName(String locator) {
            String name = locator == null ? null : bookings.get(locator.toUpperCase());
            if (name == null) {
                throw BookingException.notFound("BOOKING_NOT_OPEN", "이 대화에서 열지 않은 예약입니다. 손님이 화면의 '예약을 함께 보기' 칸에 예약번호와 성을 적어야 열립니다.");
            }
            return name;
        }
    }

    /** 손님이 화면에 적은 탈 사람. */
    record Travellers(List<BookingRequest.Passenger> passengers, String contactPhone) {
    }

    private static final Logger log = LoggerFactory.getLogger(Conversations.class);
    private static final Duration KEEP = Duration.ofHours(1);
    private static final Duration LONGEST_ANSWER = Duration.ofMinutes(2);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    Conversations(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    String start() {
        String id = UUID.randomUUID().toString();
        return guard(() -> {
            save(new Conversation(id, json.createArrayNode(), null, new LinkedHashMap<>()));
            return id;
        });
    }

    /** 한 대화에서는 한 번에 한 가지 일만 한다. */
    <T> T with(String id, Function<Conversation, T> work) {
        String busy = key(id) + ":busy";
        return guard(() -> {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(busy, "1", LONGEST_ANSWER))) {
                throw BookingException.conflict("AGENT_BUSY", "앞에 하신 말씀에 답하는 중입니다.");
            }
            try {
                return work.apply(find(id));
            } finally {
                ifPossible(() -> redis.delete(busy));
            }
        });
    }

    void save(Conversation talk) {
        redis.opsForValue().set(key(talk.id()), json.writeValueAsString(talk), KEEP);
    }

    /** 좌석을 잡았거나 환불까지 마친 뒤에 부른다. 이때 Redis가 끊겨도 이미 끝난 일을 오류로 바꾸지 않는다. */
    void saveIfPossible(Conversation talk) {
        ifPossible(() -> save(talk));
    }

    private static void ifPossible(Runnable work) {
        try {
            work.run();
        } catch (DataAccessException e) {
            log.warn("대화를 저장하지 못했습니다: {}", e.getMessage());
        }
    }

    private static <T> T guard(Supplier<T> work) {
        try {
            return work.get();
        } catch (DataAccessException e) {
            log.warn("대화하는 도중에 Redis나 Oracle이 실패했습니다.", e);
            throw BookingException.unavailable("AGENT_DOWN", "AIR 에이전트가 지금 답할 수 없습니다. 예약과 환불은 화면에서 그대로 할 수 있습니다.");
        }
    }

    private Conversation find(String id) {
        String saved = redis.opsForValue().get(key(id));
        if (saved == null) {
            throw BookingException.notFound("CONVERSATION_NOT_FOUND", "대화한 지 오래되어 닫혔습니다. 새로 시작해 주세요.");
        }
        return json.readValue(saved, Conversation.class);
    }

    private static String key(String id) {
        return "agent:{" + id + "}";
    }
}
