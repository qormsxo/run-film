package dev.runfilm.film.domain;

import java.time.Instant;

/**
 * @param statsJson 분석 통계 JSON (이벤트 수, 가린 비밀값 수 등)
 */
public record Film(
        long id,
        String slug,
        String title,
        String description,
        String editTokenHash,
        Visibility visibility,
        FilmStatus status,
        Instant startedAt,
        Instant endedAt,
        String statsJson,
        Instant createdAt) {

    public enum FilmStatus {
        ANALYZING, READY, FAILED
    }

    /** UNLISTED: 링크를 아는 사람만. PRIVATE: 작성자만 (공개 조회 API에서 404) */
    public enum Visibility {
        UNLISTED, PRIVATE
    }
}
