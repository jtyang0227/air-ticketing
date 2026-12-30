package study.air.agent;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import study.air.common.BookingException;
import study.air.common.Outside;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 제미나이 무료 API를 부른다. 승객의 이름, 연락처, 생일은 이쪽으로 보내지 않는다. */
@Component
@Outside("제미나이")
class Gemini {
    private static final Logger log = LoggerFactory.getLogger(Gemini.class);
    static final int DIMENSIONS = 768;

    private final AgentProperties settings;
    private final JsonMapper json;
    private final RestClient http;

    Gemini(AgentProperties settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(settings.timeout());
        this.http = RestClient.builder().requestFactory(requests).baseUrl("https://generativelanguage.googleapis.com/v1beta/models")
                .defaultHeader("x-goog-api-key", settings.key()).build();
    }

    /** 앞 모델이 바쁘거나 한도에 걸리면 다음 모델에 묻는다. 돌아온 content는 다음 요청에 그대로 이어 붙인다. */
    JsonNode generate(ObjectNode request) {
        requireKey();
        RestClientException last = null;
        for (String model : settings.models()) {
            try {
                JsonNode content = post(model, "generateContent", request).path("candidates").path(0).path("content");
                if (!content.path("parts").isEmpty()) {
                    return content;
                }
                log.warn("{}이 빈 답을 했습니다.", model);
            } catch (RestClientException e) {
                last = e;
                log.warn("{}이 답하지 못했습니다: {}", model, brief(e.getMessage()));
            }
        }
        throw unavailable(last);
    }

    /** 글을 뜻이 가까울수록 가까운 숫자 묶음으로 바꾼다. 저장할 글과 찾을 말은 용도를 다르게 알려 준다. */
    List<String> embed(List<String> texts, boolean searching) {
        requireKey();
        ObjectNode request = json.createObjectNode();
        ArrayNode all = request.putArray("requests");
        for (String text : texts) {
            ObjectNode one = all.addObject();
            one.put("model", "models/" + settings.embedding());
            one.putObject("content").putArray("parts").addObject().put("text", text);
            one.put("taskType", searching ? "RETRIEVAL_QUERY" : "RETRIEVAL_DOCUMENT").put("outputDimensionality", DIMENSIONS);
        }
        try {
            return post(settings.embedding(), "batchEmbedContents", request).path("embeddings").valueStream()
                    .map(e -> e.path("values").toString()).toList();
        } catch (RestClientException e) {
            throw unavailable(e);
        }
    }

    private void requireKey() {
        if (settings.key().isBlank()) {
            throw unavailable(null);
        }
    }

    private JsonNode post(String model, String work, ObjectNode body) {
        return http.post().uri("/{model}:{work}", model, work).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }

    private static BookingException unavailable(Exception e) {
        log.warn("제미나이를 쓸 수 없습니다: {}", e == null ? "키가 없거나 빈 답" : brief(e.getMessage()));
        return BookingException.unavailable("AGENT_DOWN", "AIR 에이전트가 지금 답할 수 없습니다. 예약과 환불은 화면에서 그대로 할 수 있습니다.");
    }

    private static String brief(String message) {
        return message == null ? "" : message.substring(0, Math.min(200, message.length()));
    }
}
