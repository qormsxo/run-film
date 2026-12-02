package dev.runfilm.film.domain;

import dev.runfilm.ingest.session.SessionLogFormat;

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
        CLAUDE_CODE_JSONL(SessionLogFormat.CLAUDE_CODE),
        CURSOR_JSONL(SessionLogFormat.CURSOR),
        CODEX_JSONL(SessionLogFormat.CODEX),
        GIT_BUNDLE(null),
        GIT_PATH(null);

        private final SessionLogFormat sessionFormat;

        SourceKind(SessionLogFormat sessionFormat) {
            this.sessionFormat = sessionFormat;
        }

        /** 세션 로그면 그 형식, git 입력이면 null */
        public SessionLogFormat sessionFormat() {
            return sessionFormat;
        }

        public boolean isSessionLog() {
            return sessionFormat != null;
        }

        public static SourceKind sessionLog(SessionLogFormat format) {
            for (SourceKind kind : values()) {
                if (kind.sessionFormat == format) {
                    return kind;
                }
            }
            throw new IllegalArgumentException(format.name());
        }
    }
}
