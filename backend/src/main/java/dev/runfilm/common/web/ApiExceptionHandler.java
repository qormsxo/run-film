package dev.runfilm.common.web;

import dev.runfilm.analysis.AnalysisJobRunner.AnalysisQueueFullException;
import dev.runfilm.film.application.FilmNotFoundException;
import dev.runfilm.film.application.UploadRejectedException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 오류를 RFC 9457 ProblemDetail(JSON)로 답한다.
 * 상속한 {@link ResponseEntityExceptionHandler}가 Spring MVC 표준 오류(잘못된 요청 형식 등)를 처리한다.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(UploadRejectedException.class)
    ProblemDetail uploadRejected(UploadRejectedException e) {
        return problem(e.status(), "업로드할 수 없습니다", e.getMessage());
    }

    @ExceptionHandler(FilmNotFoundException.class)
    ProblemDetail notFound(FilmNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "찾을 수 없습니다", e.getMessage());
    }

    @ExceptionHandler(AnalysisQueueFullException.class)
    ResponseEntity<ProblemDetail> busy(AnalysisQueueFullException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도하세요", e.getMessage()));
    }

    /** multipart 크기 제한(spring.servlet.multipart.*)을 넘은 요청 */
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(HttpStatus.CONTENT_TOO_LARGE, "업로드할 수 없습니다",
                "업로드 크기 제한을 넘었습니다. 파일 크기를 줄이거나 나눠서 올리세요.");
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(body);
    }

    private static ProblemDetail problem(HttpStatusCode status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
