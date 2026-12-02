package dev.runfilm.highlight;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 메이킹 필름의 한 장면.
 *
 * @param title           카드 제목 (최대 {@value #TITLE_MAX}자)
 * @param description     한 줄 설명 (최대 {@value #DESCRIPTION_MAX}자, 줄바꿈 없음)
 * @param diff            관련 코드 변경 요약
 * @param score           중요도. 2분 분량을 고를 때 높은 순으로 뽑는다.
 * @param durationSeconds 화면에 머무는 시간
 * @param triggerIndex    하이라이트가 일어난 타임라인 이벤트의 인덱스 (= event.seq)
 * @param evidenceIndexes 근거가 되는 타임라인 이벤트 인덱스 (상세 화면용, trigger 포함)
 * @param details         종류별 구조화 정보 (라우트 목록, 실패 횟수 등)
 * @param offsetSeconds   필름 안에서 시작하는 시점. 선정이 끝난 뒤 정해진다.
 */
public record Highlight(
        HighlightKind kind,
        Instant occurredAt,
        String title,
        String description,
        DiffSummary diff,
        double score,
        int durationSeconds,
        int triggerIndex,
        List<Integer> evidenceIndexes,
        Map<String, Object> details,
        int offsetSeconds) {

    public static final int TITLE_MAX = 100;
    public static final int DESCRIPTION_MAX = 300;

    public Highlight {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(occurredAt, "occurredAt");
        title = oneLine(title, TITLE_MAX);
        description = oneLine(description, DESCRIPTION_MAX);
        diff = diff == null ? DiffSummary.empty() : diff;
        evidenceIndexes = evidenceIndexes == null ? List.of() : List.copyOf(evidenceIndexes);
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    /** 탐지기가 만드는 후보. 시간은 종류별 기본값, 시작 시점은 0. */
    public static Highlight candidate(HighlightKind kind, Instant occurredAt, String title, String description,
                                      DiffSummary diff, double score, int triggerIndex,
                                      List<Integer> evidenceIndexes, Map<String, Object> details) {
        return new Highlight(kind, occurredAt, title, description, diff, score, kind.seconds(), triggerIndex,
                evidenceIndexes, details, 0);
    }

    public Highlight withDuration(int seconds) {
        return new Highlight(kind, occurredAt, title, description, diff, score, seconds, triggerIndex,
                evidenceIndexes, details, offsetSeconds);
    }

    public Highlight withOffset(int offset) {
        return new Highlight(kind, occurredAt, title, description, diff, score, durationSeconds, triggerIndex,
                evidenceIndexes, details, offset);
    }

    /** details에 항목 하나를 더한다 (예: 장면 시점의 테스트 배지) */
    public Highlight withDetail(String key, Object value) {
        java.util.Map<String, Object> merged = new java.util.LinkedHashMap<>(details);
        merged.put(key, value);
        return new Highlight(kind, occurredAt, title, description, diff, score, durationSeconds, triggerIndex,
                evidenceIndexes, merged, offsetSeconds);
    }

    /** 제목·설명만 바꾼다. 사실 정보(diff, details, 근거)는 그대로 둔다. */
    public Highlight withText(String newTitle, String newDescription) {
        return new Highlight(kind, occurredAt, newTitle, newDescription, diff, score, durationSeconds, triggerIndex,
                evidenceIndexes, details, offsetSeconds);
    }

    private static String oneLine(String text, int max) {
        String flat = text == null ? "" : text.replaceAll("\\s*\\R\\s*", " ").strip();
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
