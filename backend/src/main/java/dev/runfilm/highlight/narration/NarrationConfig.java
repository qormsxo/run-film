package dev.runfilm.highlight.narration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "runfilm.highlight.llm-narration", havingValue = "true")
class NarrationConfig {

    @Bean
    HighlightNarrator highlightNarrator(@Value("${runfilm.highlight.llm-provider:cloudflare}") String provider,
                                        CloudflareProperties cloudflare, OllamaProperties ollama) {
        return new AiNarrator(switch (provider) {
            case "cloudflare" -> new CloudflareSummaryClient(cloudflare);
            case "ollama" -> new OllamaSummaryClient(ollama);
            default -> throw new IllegalStateException("모르는 AI입니다: " + provider + " (cloudflare 또는 ollama)");
        });
    }
}
