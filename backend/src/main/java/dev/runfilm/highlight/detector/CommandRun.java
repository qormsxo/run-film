package dev.runfilm.highlight.detector;

import java.time.Instant;

/**
 * 세션 로그의 명령 실행(COMMAND_RUN)과 그 결과(TOOL_RESULT)를 짝지은 것.
 *
 * @param callIndex   명령 실행 이벤트의 타임라인 인덱스
 * @param resultIndex 결과 이벤트의 타임라인 인덱스
 * @param finishedAt  결과 시각
 * @param exitCode    종료 코드. 알 수 없으면 null.
 * @param rejected    사용자가 실행을 거부함
 * @param interrupted 실행 중 중단됨
 */
public record CommandRun(
        int callIndex,
        int resultIndex,
        Instant finishedAt,
        String command,
        Integer exitCode,
        boolean rejected,
        boolean interrupted,
        String output) {

    /** 정상적으로 끝나서 성공·실패를 판단할 수 있는 실행인가 */
    public boolean completed() {
        return !rejected && !interrupted && exitCode != null;
    }

    public boolean succeeded() {
        return completed() && exitCode == 0;
    }

    public boolean failed() {
        return completed() && exitCode != 0;
    }
}
