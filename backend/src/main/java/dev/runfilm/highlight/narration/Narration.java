package dev.runfilm.highlight.narration;

/**
 * {@link HighlightNarrator}가 돌려주는 새 문구. 빈 값은 원래 문구(규칙 기반 문구 또는 원문)를 유지한다는 뜻이다.
 *
 * @param sawSummary   "AI가 내놓은 것" 요약
 * @param askedSummary "요구한 것" 요약
 */
public record Narration(String title, String description, String sawSummary, String askedSummary) {

    public Narration(String title, String description) {
        this(title, description, null, null);
    }

    public static Narration summary(String saw, String asked) {
        return new Narration(null, null, saw, asked);
    }
}
