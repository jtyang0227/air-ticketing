package study.air.agent;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** models는 앞에서부터 차례로 쓴다. recall은 질문마다 함께 보내는 노트 수이고, 0이면 기억 없이 답한다(효과를 비교할 때만 쓴다). */
@ConfigurationProperties("air.agent")
record AgentProperties(String key, List<String> models, String embedding, Duration timeout, int recall) {
}
