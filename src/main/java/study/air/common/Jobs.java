package study.air.common;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 정해진 시간마다 도는 일을 켠다. 시험에서는 꺼 두고 직접 부른다. */
@Configuration
@EnableScheduling
@ConditionalOnBooleanProperty("air.jobs")
class Jobs {
}
