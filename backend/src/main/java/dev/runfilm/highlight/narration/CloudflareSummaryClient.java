package dev.runfilm.highlight.narration;

import java.util.List;
import java.util.Map;

/** Cloudflare Workers AI. 무료 한도를 넘으면 오류가 오고, 그러면 원문을 보여 준다. */
final class CloudflareSummaryClient implements SummaryClient {

    private final CloudflareProperties properties;
    private final AiHttp http;

    CloudflareSummaryClient(CloudflareProperties properties) {
        if (isBlank(properties.accountId()) || isBlank(properties.apiToken())) {
            throw new IllegalStateException("AI 요약을 켜려면 CLOUDFLARE_ACCOUNT_ID와 CLOUDFLARE_AI_TOKEN이 필요합니다");
        }
        this.properties = properties;
        this.http = new AiHttp("Cloudflare AI", properties.timeout());
    }

    @Override
    public String complete(String instructions, String content, int maxTokens) {
        return http.post(properties.baseUrl() + "/accounts/" + properties.accountId() + "/ai/v1/chat/completions",
                        properties.apiToken(), Map.of(
                                "model", properties.model(),
                                "temperature", 0,
                                "max_tokens", maxTokens,
                                "chat_template_kwargs", Map.of("enable_thinking", false),
                                "messages", List.of(
                                        Map.of("role", "system", "content", instructions),
                                        Map.of("role", "user", "content", content))))
                .path("choices").path(0).path("message").path("content").asString("");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
