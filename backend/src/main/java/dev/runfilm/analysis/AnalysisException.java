package dev.runfilm.analysis;

/** 분석을 끝낼 수 없는 입력. 메시지는 작업 상태 조회로 사용자에게 보여 준다. */
public class AnalysisException extends RuntimeException {

    public AnalysisException(String message) {
        super(message);
    }
}
