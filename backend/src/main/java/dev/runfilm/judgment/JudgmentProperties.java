package dev.runfilm.judgment;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param llmClassification {@link LlmTurnClassifier} 빈이 있을 때 LLM 재분류를 쓸지 */
@ConfigurationProperties("runfilm.judgment")
public record JudgmentProperties(Boolean llmClassification) {

    public JudgmentProperties {
        llmClassification = llmClassification != null && llmClassification;
    }

    public static JudgmentProperties defaults() {
        return new JudgmentProperties(null);
    }
}
