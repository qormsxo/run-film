package dev.runfilm.highlight.narration;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param apiToken Workers AI 실행 권한만 가진 토큰. 환경 변수로만 넣는다. */
@ConfigurationProperties("runfilm.cloudflare")
public record CloudflareProperties(String baseUrl, String accountId, String apiToken, String model, Duration timeout) {

    public CloudflareProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.cloudflare.com/client/v4" : baseUrl;
        model = model == null || model.isBlank() ? "@cf/google/gemma-4-26b-a4b-it" : model;
        timeout = timeout == null ? Duration.ofSeconds(120) : timeout;
    }

    @Override
    public String toString() {
        return "CloudflareProperties[model=" + model + "]";
    }
}
