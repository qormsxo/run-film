package dev.runfilm.film.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 업로드 제한. 저장소 bundle의 최대 크기는 {@code runfilm.git.max-bundle-bytes}를 따른다.
 * 요청 전체 크기는 {@code spring.servlet.multipart.*}와 nginx {@code client_max_body_size}에서도 막는다.
 *
 * @param maxSessionFiles   한 번에 올릴 수 있는 세션 로그 파일 수
 * @param maxSessionLogSize 세션 로그 파일 하나의 최대 크기
 * @param maxTotalSize      한 요청에 올리는 파일 전체 크기
 */
@ConfigurationProperties("runfilm.upload")
public record UploadProperties(Integer maxSessionFiles, DataSize maxSessionLogSize, DataSize maxTotalSize) {

    public UploadProperties {
        maxSessionFiles = maxSessionFiles == null ? 20 : maxSessionFiles;
        maxSessionLogSize = maxSessionLogSize == null ? DataSize.ofMegabytes(50) : maxSessionLogSize;
        maxTotalSize = maxTotalSize == null ? DataSize.ofMegabytes(250) : maxTotalSize;
    }
}
