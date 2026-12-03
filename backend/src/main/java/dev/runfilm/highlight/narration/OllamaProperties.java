package dev.runfilm.highlight.narration;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 내 컴퓨터(또는 서버)에서 돌리는 Ollama 설정.
 *
 * @param timeout 판단 하나를 요약할 때 기다리는 최대 시간
 */
@ConfigurationProperties("runfilm.ollama")
public record OllamaProperties(String baseUrl, String model, Duration timeout) {

    public OllamaProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://localhost:11434" : baseUrl.replaceAll("/+$", "");
        model = model == null || model.isBlank() ? "gemma3:12b" : model;
        timeout = timeout == null ? Duration.ofMinutes(4) : timeout;
    }
}
