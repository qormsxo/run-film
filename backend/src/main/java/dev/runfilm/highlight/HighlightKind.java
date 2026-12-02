package dev.runfilm.highlight;

/**
 * 하이라이트 종류와 화면에 머무는 기본 시간(초).
 * 2분(120초)에 8~12개가 들어가도록 8~12초 사이로 잡았다.
 */
public enum HighlightKind {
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
