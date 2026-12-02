package dev.runfilm.judgment;

/**
 * 사용자 턴의 유형. 면접관이 "이 사람이 AI를 어떻게 다뤘나"를 보는 기준이다.
 * 한 턴에 여러 유형이 붙을 수 있고, 대표 유형은 {@link #priority()}가 높은 것이다.
 */
public enum TurnType {
    /** 문제를 정의하고 쪼개서 시킨 것 */
    REQUEST("요청", 1),
    /** 검증 요구: 테스트 추가, 엣지 케이스, 직접 실행 확인 */
    VERIFICATION("검증 요청", 2),
    /** AI 결과에서 문제를 잡아 고치라고 한 것 */
    CORRECTION("수정 요청", 3),
    /** AI 제안을 거절하거나 선택지 중에서 고른 것 */
    DECISION("거절과 결정", 4),
    /** 요구사항이나 접근 방식을 바꾼 것 */
    DIRECTION_CHANGE("방향 전환", 5);

    private final String label;
    private final int priority;

    TurnType(String label, int priority) {
        this.label = label;
        this.priority = priority;
    }

    public String label() {
        return label;
    }

    public int priority() {
        return priority;
    }
}
