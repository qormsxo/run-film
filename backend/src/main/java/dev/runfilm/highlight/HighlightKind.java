package dev.runfilm.highlight;

/**
 * 하이라이트 종류와 화면에 머무는 기본 시간(초).
 * 2분(120초)에 8~12개가 들어가도록 8~12초 사이로 잡았다.
 *
 * <p>필름은 사용자 턴의 판단 유형({@link dev.runfilm.judgment.TurnType})과 같은 이름의 다섯 종류를 쓴다.
 * 그 아래 다섯 종류(API_CREATED 등)는 예전 탐지기용이며 지금 필름에는 쓰지 않는다.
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
    DIRECTION_CHANGE(12),

    /** API 라우트가 처음 생긴 순간. 프로젝트의 첫 API는 따로 표시하고 더 오래 보여 준다. */
    API_CREATED(10),
    /** 실패하던 테스트가 코드 수정 후 통과한 순간 */
    TEST_RED_TO_GREEN(12),
    /** 변경 줄 수가 큰 리팩터링 커밋 */
    LARGE_REFACTOR(10),
    /** 새 디렉터리(모듈)가 생긴 커밋 */
    NEW_MODULE(8),
    /** 실패하던 빌드·실행 명령이 코드 수정 후 성공한 순간 */
    ERROR_RESOLVED(10);

    private final int seconds;

    HighlightKind(int seconds) {
        this.seconds = seconds;
    }

    public int seconds() {
        return seconds;
    }
}
