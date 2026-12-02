package dev.runfilm.film.domain;

/**
 * 필름에 올라온 입력 하나.
 *
 * @param storageKey 업로드 파일의 저장 위치. 분석 후 원본을 지웠으면 null.
 * @param location   GIT_PATH 일 때 서버의 저장소 경로
 */
public record SourceFile(
        long id,
        long filmId,
        SourceKind kind,
        String originalName,
        long sizeBytes,
        String sha256,
        String storageKey,
        String location) {

    public enum SourceKind {
        CLAUDE_CODE_JSONL, GIT_BUNDLE, GIT_PATH
    }
}
