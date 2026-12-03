package dev.runfilm.highlight.narration;

import java.util.List;
import java.util.Map;

/** 같은 컴퓨터에서 도는 Ollama. 대화가 바깥으로 나가지 않는다. */
final class OllamaSummaryClient implements SummaryClient {

    private final OllamaProperties properties;
    private final AiHttp http;

    OllamaSummaryClient(OllamaProperties properties) {
        this.properties = properties;
        this.http = new AiHttp("Ollama", properties.timeout());
    }

    @Override
    public String complete(String instructions, String content, int maxTokens) {
        return http.post(properties.baseUrl() + "/api/chat", null, Map.of(
                        "model", properties.model(),
                        "stream", false,
                        "keep_alive", "10m",
                        "options", Map.of("temperature", 0, "num_ctx", 32768, "num_predict", maxTokens),
                        "messages", List.of(
                                Map.of("role", "system", "content", instructions),
                                Map.of("role", "user", "content", content))))
                .path("message").path("content").asString("");
    }
}
