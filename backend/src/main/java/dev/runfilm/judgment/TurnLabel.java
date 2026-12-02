package dev.runfilm.judgment;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 턴에 붙은 분류 하나.
 *
 * @param subtype       세부 유형 (예: 수정 요청의 BUG, 결정의 REJECT). 없으면 null.
 * @param matchedPhrase 분류 근거가 된 표현이나 신호. 화면에 그대로 보여 준다.
 * @param confidence    0~1. 구조 신호는 높고, 키워드 하나만 걸리면 낮다.
 */
public record TurnLabel(TurnType type, String subtype, String matchedPhrase, double confidence) {

    /** 대표 유형을 고를 때의 순서: 유형 우선순위, 같으면 확신도 */
    public static final Comparator<TurnLabel> PRIMARY_ORDER = Comparator
            .comparingInt((TurnLabel l) -> l.type().priority())
            .thenComparingDouble(TurnLabel::confidence);

    public TurnLabel {
        Objects.requireNonNull(type, "type");
        confidence = Math.max(0, Math.min(1, confidence));
    }

    public static TurnLabel primaryOf(List<TurnLabel> labels) {
        return labels.stream().max(PRIMARY_ORDER).orElseThrow();
    }
}
