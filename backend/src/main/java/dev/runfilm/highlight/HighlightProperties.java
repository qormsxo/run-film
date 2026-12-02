package dev.runfilm.highlight;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param targetSeconds            필름 전체 길이 목표 (초)
 * @param minCount                 후보가 충분하면 최소 이만큼은 고른다
 * @param maxCount                 최대 하이라이트 수
 * @param maxPerKind               1차 선정에서 한 종류가 차지할 수 있는 최대 수 (한 종류로 도배되지 않게)
 * @param refactorMinLines         큰 리팩터링으로 볼 최소 변경 줄 수 (추가 + 삭제)
 * @param refactorMinDeletionRatio 변경 중 삭제 비율이 이 이상이면 기능 추가가 아니라 리팩터링으로 본다
 * @param refactorMinRenames       이름 변경 파일이 이 이상이어도 리팩터링으로 본다
 * @param moduleMinFiles           새 디렉터리에 파일이 이 이상 생겨야 새 모듈로 본다
 * @param llmNarration             true면 등록된 {@link dev.runfilm.highlight.narration.HighlightNarrator}로 제목·설명을 다시 쓴다
 */
@ConfigurationProperties("runfilm.highlight")
public record HighlightProperties(
        Integer targetSeconds,
        Integer minCount,
        Integer maxCount,
        Integer maxPerKind,
        Integer refactorMinLines,
        Double refactorMinDeletionRatio,
        Integer refactorMinRenames,
        Integer moduleMinFiles,
        Boolean llmNarration) {

    public HighlightProperties {
        targetSeconds = targetSeconds == null ? 120 : targetSeconds;
        minCount = minCount == null ? 8 : minCount;
        maxCount = maxCount == null ? 12 : maxCount;
        maxPerKind = maxPerKind == null ? 4 : maxPerKind;
        refactorMinLines = refactorMinLines == null ? 200 : refactorMinLines;
        refactorMinDeletionRatio = refactorMinDeletionRatio == null ? 0.3 : refactorMinDeletionRatio;
        refactorMinRenames = refactorMinRenames == null ? 3 : refactorMinRenames;
        moduleMinFiles = moduleMinFiles == null ? 2 : moduleMinFiles;
        llmNarration = llmNarration != null && llmNarration;
    }

    public static HighlightProperties defaults() {
        return new HighlightProperties(null, null, null, null, null, null, null, null, null);
    }
}
