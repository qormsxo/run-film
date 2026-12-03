package dev.runfilm.highlight.narration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "runfilm.highlight.llm-narration", havingValue = "true")
class NarrationConfig {

    @Bean
    SummaryClient summaryClient(CloudflareProperties cloudflare) {
        return new CloudflareSummaryClient(cloudflare);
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
