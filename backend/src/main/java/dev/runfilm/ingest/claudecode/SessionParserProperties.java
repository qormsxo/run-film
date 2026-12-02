package dev.runfilm.ingest.claudecode;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 세션 로그에서 이벤트에 담는 텍스트의 최대 길이. 넘으면 잘라 내고 {@code …truncated} 속성을 붙인다.
 *
 * @param maxTextChars        프롬프트, 응답 문장, 명령어
 * @param maxFileContentChars Write 내용, Edit 전·후 문자열
 * @param maxOutputChars      도구 실행 결과 출력
 */
@ConfigurationProperties("runfilm.session")
public record SessionParserProperties(Integer maxTextChars, Integer maxFileContentChars, Integer maxOutputChars) {

    public SessionParserProperties {
        maxTextChars = maxTextChars == null ? 4_000 : maxTextChars;
        maxFileContentChars = maxFileContentChars == null ? 20_000 : maxFileContentChars;
        maxOutputChars = maxOutputChars == null ? 4_000 : maxOutputChars;
    }

    public static SessionParserProperties defaults() {
        return new SessionParserProperties(null, null, null);
    }
}
