package dev.runfilm.film.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl 공유 링크 앞부분 (사람이 여는 프론트엔드 주소). 배포할 때 실제 도메인으로 바꾼다.
 */
@ConfigurationProperties("runfilm.public")
public record PublicUrlProperties(String baseUrl) {

    public PublicUrlProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://localhost:3000" : baseUrl.replaceAll("/+$", "");
    }

    /** 면접관에게 보내는 링크: 트레일러 화면 */
    public String filmPage(String slug) {
        return baseUrl + "/f/" + slug;
    }
}
