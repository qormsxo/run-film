package dev.runfilm.storage;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dir     업로드 원본을 둘 디렉터리
 * @param keepRaw true면 분석이 끝나도 원본을 지우지 않는다. 기본은 false: 원본 로그에는 가리기 전의 비밀값이 있으므로 오래 두지 않는다.
 */
@ConfigurationProperties("runfilm.storage")
public record StorageProperties(Path dir, Boolean keepRaw) {

    public StorageProperties {
        dir = dir == null ? Path.of("data", "uploads") : dir;
        keepRaw = keepRaw != null && keepRaw;
    }
}
