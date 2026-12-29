package study.air.sale;

import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.lettuce.core.ClientOptions;

@Configuration
class RedisSettings {
    /** Redis가 끊기면 명령을 쌓아 두고 기다리지 않고 바로 실패시킨다. 기다리면 일반 손님이 쓸 서버 자리까지 막힌다. */
    @Bean
    LettuceClientOptionsBuilderCustomizer failFast() {
        return options -> options.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }
}
