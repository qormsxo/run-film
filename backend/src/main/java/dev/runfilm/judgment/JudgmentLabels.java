package dev.runfilm.judgment;

import java.util.Map;

/** 유형·세부 유형의 화면 표시 이름 */
public final class JudgmentLabels {

    private static final Map<String, String> SUBTYPES = Map.ofEntries(
            Map.entry("CORRECTION/BUG", "버그"),
            Map.entry("CORRECTION/PERFORMANCE", "성능"),
            Map.entry("CORRECTION/DESIGN", "설계"),
            Map.entry("CORRECTION/SECURITY", "보안"),
            Map.entry("CORRECTION/NAMING", "표현"),
            Map.entry("CORRECTION/UX", "화면"),
            Map.entry("CORRECTION/OTHER", "기타"),
            Map.entry("VERIFICATION/TEST", "테스트"),
            Map.entry("VERIFICATION/EDGE_CASE", "엣지 케이스"),
            Map.entry("VERIFICATION/RUN", "직접 실행"),
            Map.entry("DECISION/REJECT", "거절"),
            Map.entry("DECISION/CHOOSE", "선택"),
            Map.entry("DECISION/APPROVE", "승인"),
            Map.entry("REQUEST/DECOMPOSED", "나눠서 요청"),
            Map.entry("REQUEST/QUESTION", "질문"));

    private JudgmentLabels() {
    }

    /** 세부 유형 이름. 없으면 null. */
    public static String subtype(TurnType type, String subtype) {
        return subtype == null ? null : SUBTYPES.get(type.name() + "/" + subtype);
    }

    /** 예: "수정 요청 · 버그", "방향 전환" */
    public static String title(TurnLabel label) {
        String sub = subtype(label.type(), label.subtype());
        return sub == null ? label.type().label() : label.type().label() + " · " + sub;
    }
}
