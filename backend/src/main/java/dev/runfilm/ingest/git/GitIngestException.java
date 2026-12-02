package dev.runfilm.ingest.git;

/** 저장소를 열거나 읽지 못했을 때. 메시지는 사용자에게 보여 줘도 되는 내용만 담는다. */
public class GitIngestException extends RuntimeException {

    public GitIngestException(String message) {
        super(message);
    }

    public GitIngestException(String message, Throwable cause) {
        super(message, cause);
    }
}
