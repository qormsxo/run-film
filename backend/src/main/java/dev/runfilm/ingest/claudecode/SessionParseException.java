package dev.runfilm.ingest.claudecode;

/** 세션 로그 파일 자체를 읽지 못했을 때. 줄 하나가 깨진 경우는 예외 대신 {@link SessionParseResult#invalidLines()}에 센다. */
public class SessionParseException extends RuntimeException {

    public SessionParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
