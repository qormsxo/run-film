package dev.runfilm.highlight.narration;

/** {@link HighlightNarrator}가 돌려주는 새 문구. 빈 값은 규칙 기반 문구를 유지한다는 뜻이다. */
public record Narration(String title, String description) {
}
