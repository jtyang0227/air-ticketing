package study.air.agent;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** models는 앞에서부터 차례로 쓴다. memory를 끄면 규칙 노트 없이 답한다(효과를 비교할 때만 끈다). */
@ConfigurationProperties("air.agent")
record AgentProperties(String key, List<String> models, String embedding, Duration timeout, boolean memory) {
}
