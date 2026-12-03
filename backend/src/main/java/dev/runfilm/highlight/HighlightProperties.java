package dev.runfilm.highlight;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param targetSeconds            필름 전체 길이 목표 (초)
 * @param minCount                 후보가 충분하면 최소 이만큼은 고른다
 * @param maxCount                 최대 하이라이트 수
 * @param maxPerKind               1차 선정에서 한 종류가 차지할 수 있는 최대 수 (한 종류로 도배되지 않게)
 * @param llmNarration             true면 등록된 {@link dev.runfilm.highlight.narration.HighlightNarrator}로 제목·설명을 다시 쓴다
 */
@ConfigurationProperties("runfilm.highlight")
public record HighlightProperties(
        Integer targetSeconds,
        Integer minCount,
        Integer maxCount,
        Integer maxPerKind,
        Boolean llmNarration) {

    public HighlightProperties {
        targetSeconds = targetSeconds == null ? 120 : targetSeconds;
        minCount = minCount == null ? 8 : minCount;
        maxCount = maxCount == null ? 12 : maxCount;
        maxPerKind = maxPerKind == null ? 4 : maxPerKind;
        llmNarration = llmNarration != null && llmNarration;
    }

    public static HighlightProperties defaults() {
        return new HighlightProperties(null, null, null, null, null);
    }
}
