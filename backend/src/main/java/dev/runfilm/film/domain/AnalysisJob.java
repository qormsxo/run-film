package dev.runfilm.film.domain;

import java.time.Instant;

public record AnalysisJob(
        long id,
        long filmId,
        JobStatus status,
        String step,
        int progress,
        String error,
        int attempts,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {

    public enum JobStatus {
        QUEUED, RUNNING, SUCCEEDED, FAILED
    }
}
