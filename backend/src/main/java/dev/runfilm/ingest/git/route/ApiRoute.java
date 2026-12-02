package dev.runfilm.ingest.git.route;

import java.util.Objects;

/**
 * 소스 코드에서 찾아낸 HTTP 라우트 하나.
 *
 * @param method    GET, POST ... 메서드 제한이 없는 Spring {@code @RequestMapping}은 {@code ANY}
 * @param path      클래스·라우터 prefix까지 합친 경로. 상수처럼 문자열 리터럴이 아니라 값을 알 수 없는 부분은 {@code ${표현식}}으로 남긴다.
 * @param framework 어떤 규칙으로 찾았는지
 * @param file      라우트가 정의된 파일 (저장소 기준 경로)
 */
public record ApiRoute(String method, String path, RouteFramework framework, String file) {

    public ApiRoute {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(framework, "framework");
        Objects.requireNonNull(file, "file");
    }

    /** 같은 라우트인지 비교하는 키. 파일이 옮겨져도 같은 라우트로 본다. */
    public String key() {
        return method + " " + path;
    }

    @Override
    public String toString() {
        return key();
    }
}
