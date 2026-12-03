package dev.runfilm.highlight;

/**
 * 하이라이트 종류와 화면에 머무는 기본 시간(초).
 * 2분(120초)에 8~12개가 들어가도록 8~12초 사이로 잡았다.
 * 사용자 턴의 판단 유형({@link dev.runfilm.judgment.TurnType})과 이름이 같다.
 */
public enum HighlightKind {
    /** 문제를 정의하고 쪼개서 시킨 것 */
    REQUEST(10),
    /** AI 결과에서 문제를 잡아 고치라고 한 것. "본 것"을 읽을 시간이 필요해 조금 길다. */
    CORRECTION(12),
    /** 테스트, 엣지 케이스, 직접 실행 확인을 요구한 것 */
    VERIFICATION(10),
    /** AI 제안을 거절하거나 선택지 중에서 고른 것 */
    DECISION(10),
    /** 요구사항이나 접근 방식을 바꾼 것 */
    DIRECTION_CHANGE(12);

    private final int seconds;

    HighlightKind(int seconds) {
        this.seconds = seconds;
    }

    public int seconds() {
        return seconds;
    }
}
