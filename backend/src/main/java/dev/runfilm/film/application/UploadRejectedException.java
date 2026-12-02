package dev.runfilm.film.application;

import org.springframework.http.HttpStatus;

/** 업로드 요청을 받을 수 없을 때. 메시지는 사용자에게 그대로 보여 준다. */
public class UploadRejectedException extends RuntimeException {

    private final HttpStatus status;

    public UploadRejectedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public static UploadRejectedException badRequest(String message) {
        return new UploadRejectedException(HttpStatus.BAD_REQUEST, message);
    }

    public static UploadRejectedException tooLarge(String message) {
        return new UploadRejectedException(HttpStatus.CONTENT_TOO_LARGE, message);
    }

    public HttpStatus status() {
        return status;
    }
}
