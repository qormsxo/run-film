package dev.runfilm.ingest.timeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.git.route.RouteFramework;
import org.junit.jupiter.api.Test;

class TimelineMergerTest {

    final TimelineMerger merger = new TimelineMerger();

    static Instant at(String time) {
        return Instant.parse("2026-11-30T" + time + "Z");
    }

    static TimelineEvent session(String time, String summary) {
        return session(time, "s1", EventType.TOOL_CALL, summary);
    }

    static TimelineEvent session(String time, String sessionId, EventType type, String summary) {
        return TimelineEvent.session(at(time), sessionId, type, summary, null, Map.of());
    }

    static GitCommit commit(String time, String sha, String message) {
        return new GitCommit(sha, List.of(), "Tester", at(time), at(time), ZoneOffset.UTC, message,
                List.of(), List.of(), List.of());
    }

    static List<String> summaries(List<TimelineEvent> timeline) {
        return timeline.stream().map(TimelineEvent::summary).toList();
    }

    @Test
    void 세션_이벤트와_커밋을_시간순으로_섞는다() {
        List<TimelineEvent> sessionEvents = List.of(
                session("01:00:00.000", "프롬프트"),
                session("01:10:00.000", "테스트 실행"),
                session("01:30:00.000", "리팩터링"));
        List<GitCommit> commits = List.of(
                commit("01:05:00", "a".repeat(40), "첫 커밋"),
                commit("01:20:00", "b".repeat(40), "두 번째 커밋"));

        List<TimelineEvent> timeline = merger.merge(sessionEvents, commits);

        assertThat(summaries(timeline)).containsExactly(
                "프롬프트", "aaaaaaa 첫 커밋", "테스트 실행", "bbbbbbb 두 번째 커밋", "리팩터링");
        assertThat(timeline).extracting(TimelineEvent::source).containsExactly(
                EventSource.SESSION, EventSource.GIT, EventSource.SESSION, EventSource.GIT, EventSource.SESSION);
    }

    @Test
    void 정렬되지_않은_여러_세션의_이벤트도_시간순으로_맞춘다() {
        List<TimelineEvent> sessionEvents = List.of(
                session("02:00:00.000", "s2", EventType.USER_PROMPT, "세션2 시작"),
                session("01:00:00.000", "s1", EventType.USER_PROMPT, "세션1 시작"),
                session("02:30:00.000", "s2", EventType.ASSISTANT_MESSAGE, "세션2 응답"),
                session("01:30:00.000", "s1", EventType.ASSISTANT_MESSAGE, "세션1 응답"));

        List<TimelineEvent> timeline = merger.merge(sessionEvents, List.of());

        assertThat(summaries(timeline)).containsExactly("세션1 시작", "세션1 응답", "세션2 시작", "세션2 응답");
    }

    @Test
    void 커밋은_같은_초_안의_세션_이벤트보다_뒤에_온다() {
        // 01:00:05.300 에 git commit 명령 실행 → 커밋 시각은 초 단위라 01:00:05 로 기록됨
        List<TimelineEvent> sessionEvents = List.of(
                session("01:00:04.900", "git add"),
                session("01:00:05.300", "git commit 실행"),
                session("01:00:05.800", "커밋 결과"),
                session("01:00:06.000", "다음 작업"));
        List<GitCommit> commits = List.of(commit("01:00:05", "c".repeat(40), "feat: 기능"));

        List<TimelineEvent> timeline = merger.merge(sessionEvents, commits);

        assertThat(summaries(timeline)).containsExactly(
                "git add", "git commit 실행", "커밋 결과", "ccccccc feat: 기능", "다음 작업");
    }

    @Test
    void 시각이_같은_세션_이벤트는_입력_순서를_유지한다() {
        List<TimelineEvent> sessionEvents = List.of(
                session("01:00:00.000", "도구 호출"),
                session("01:00:00.000", "도구 결과"),
                session("01:00:00.000", "응답"));

        assertThat(summaries(merger.merge(sessionEvents, List.of())))
                .containsExactly("도구 호출", "도구 결과", "응답");
    }

    @Test
    void 커밋_이벤트에_커밋_상세와_요약을_담는다() {
        ApiRoute route = new ApiRoute("POST", "/api/films", RouteFramework.SPRING, "FilmController.java");
        GitCommit commit = new GitCommit("d".repeat(40), List.of(), "Tester", at("01:00:00"), at("01:00:00"),
                ZoneOffset.UTC, "feat: 필름 생성 API\n\n본문", List.of(), List.of(route), List.of());

        TimelineEvent event = merger.merge(List.of(), List.of(commit)).getFirst();

        assertThat(event.type()).isEqualTo(EventType.COMMIT);
        assertThat(event.sessionId()).isNull();
        assertThat(event.summary()).isEqualTo("ddddddd feat: 필름 생성 API");
        assertThat(event.detail()).isInstanceOfSatisfying(EventDetail.Commit.class,
                detail -> assertThat(detail.commit().newRoutes()).containsExactly(route));
    }

    @Test
    void 빈_입력이면_빈_타임라인() {
        assertThat(merger.merge(List.of(), List.of())).isEmpty();
    }

    @Test
    void 세션_목록에_커밋_이벤트가_섞이면_거부한다() {
        TimelineEvent commitEvent = TimelineEvent.commit(commit("01:00:00", "e".repeat(40), "x"));

        assertThatThrownBy(() -> merger.merge(List.of(commitEvent), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 세션_이벤트에_COMMIT_타입은_쓸_수_없다() {
        assertThatThrownBy(() -> session("01:00:00.000", "s1", EventType.COMMIT, "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 긴_요약은_잘라서_말줄임표를_붙인다() {
        TimelineEvent event = session("01:00:00.000", "가".repeat(400));

        assertThat(event.summary()).hasSize(TimelineEvent.SUMMARY_MAX_LENGTH).endsWith("…");
    }
}
