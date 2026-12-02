package dev.runfilm.ingest.timeline;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import dev.runfilm.ingest.git.GitCommit;

/**
 * 타임라인의 한 칸. 세션 로그 파서와 git 리더의 결과를 이 형태로 맞춘 뒤 {@link TimelineMerger}로 합친다.
 *
 * @param sessionId 세션 이벤트일 때 어느 세션인지. 커밋이면 null.
 * @param summary   목록에 보여 줄 한 줄 (최대 {@value #SUMMARY_MAX_LENGTH}자)
 * @param filePath  파일 하나와 관련된 이벤트일 때 그 경로. 아니면 null.
 */
public record TimelineEvent(
        Instant occurredAt,
        EventSource source,
        EventType type,
        String sessionId,
        String summary,
        String filePath,
        EventDetail detail) {

    public static final int SUMMARY_MAX_LENGTH = 300;

    public TimelineEvent {
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(detail, "detail");
        summary = truncate(summary == null ? "" : summary.strip());

        boolean commitDetail = detail instanceof EventDetail.Commit;
        if (commitDetail != (source == EventSource.GIT)) {
            throw new IllegalArgumentException("GIT 이벤트는 Commit 상세를, SESSION 이벤트는 Session 상세를 가져야 합니다");
        }
        if ((type == EventType.COMMIT) != (source == EventSource.GIT)) {
            throw new IllegalArgumentException("COMMIT 타입은 GIT 이벤트에만 쓸 수 있습니다");
        }
    }

    /** 세션 로그 파서가 이벤트를 만들 때 쓰는 팩토리 */
    public static TimelineEvent session(Instant occurredAt, String sessionId, EventType type, String summary,
                                        String filePath, Map<String, Object> attributes) {
        Objects.requireNonNull(sessionId, "sessionId");
        return new TimelineEvent(occurredAt, EventSource.SESSION, type, sessionId, summary, filePath,
                new EventDetail.Session(attributes));
    }

    public static TimelineEvent commit(GitCommit commit) {
        return new TimelineEvent(commit.committedAt(), EventSource.GIT, EventType.COMMIT, null,
                commit.shortSha() + " " + commit.subject(), null, new EventDetail.Commit(commit));
    }

    private static String truncate(String text) {
        if (text.length() <= SUMMARY_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, SUMMARY_MAX_LENGTH - 1) + "…";
    }
}
