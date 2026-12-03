package dev.runfilm.highlight.narration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "runfilm.highlight.llm-narration", havingValue = "true")
class NarrationConfig {

    @Bean
    SummaryClient summaryClient(@Value("${runfilm.highlight.llm-provider:cloudflare}") String provider,
                                CloudflareProperties cloudflare, OllamaProperties ollama) {
        return switch (provider) {
            case "cloudflare" -> new CloudflareSummaryClient(cloudflare);
            case "ollama" -> new OllamaSummaryClient(ollama);
            default -> throw new IllegalStateException("모르는 AI입니다: " + provider + " (cloudflare 또는 ollama)");
        };
    }

    @Bean
    HighlightNarrator highlightNarrator(SummaryClient client) {
        return new AiNarrator(client);
    }

    @Bean
    StoryTeller storyTeller(SummaryClient client) {
        return new StoryTeller(client);
    }
}
