package dev.runfilm.ingest.masking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;

/** 실제로 새던 경우: .env 값이 명령 결과 요약에 남았다 ("exit 0 · DB_PASSWORD=hunter22-secret") */
class KnownSecretScrubTest {

    static final Instant T = Instant.parse("2026-11-30T10:00:00Z");

    final TimelineMasker masker = new TimelineMasker();

    static TimelineEvent event(EventType type, String summary, Map<String, Object> attrs) {
        return TimelineEvent.session(T, "s", type, summary, null, attrs);
    }

    @Test
    void 한_곳에서_가린_값을_요약과_다른_이벤트와_커밋에서도_지운다() {
        List<TimelineEvent> events = List.of(
                event(EventType.COMMAND_RUN, "cat .env", Map.of("toolUseId", "c1", "command", "cat .env")),
                event(EventType.TOOL_RESULT, "exit 0 · DB_PASSWORD=hunter22-secret",
                        Map.of("toolUseId", "c1", "output", "DB_PASSWORD=hunter22-secret")),
                event(EventType.COMMAND_RUN, "curl -u admin:hunter22-secret http://db",
                        Map.of("toolUseId", "c2", "command", "curl -u admin:hunter22-secret http://db")));
        GitCommit commit = new GitCommit("a".repeat(40), List.of(), "T", T, T, ZoneOffset.UTC,
                "비번 hunter22-secret 로 바꿈", List.of(), List.of(), List.of());
        MaskingReport report = new MaskingReport();

        TimelineMasker.Masked masked = masker.maskAll(events, List.of(commit), report);

        assertThat(masked.sessionEvents().get(1).summary()).isEqualTo("exit 0 · DB_PASSWORD=[MASKED:KNOWN_SECRET]");
        assertThat(((EventDetail.Session) masked.sessionEvents().get(2).detail()).attributes())
                .containsEntry("command", "curl -u admin:[MASKED:KNOWN_SECRET] http://db");
        assertThat(masked.commits().getFirst().message()).isEqualTo("비번 [MASKED:KNOWN_SECRET] 로 바꿈");
        assertThat(report.counts()).containsEntry("KNOWN_SECRET", 4);
    }

    @Test
    void 홈_경로와_이메일에서_본_사람_이름을_맨_단어로_나와도_지운다() {
        // 실제로 새던 경우: 경로 밖에 사용자 이름만 따로 나온 명령
        List<TimelineEvent> events = List.of(
                event(EventType.COMMAND_RUN, "ls C:/Users/hongjr/project", Map.of("command", "ls C:/Users/hongjr/project")),
                event(EventType.USER_PROMPT, "연락처 hong.dev77@example.com", Map.of("text", "연락처 hong.dev77@example.com")),
                event(EventType.TOOL_RESULT, "whoami → hongjr", Map.of("output", "HongJr\nhong.dev77 계정\nhongjr2 는 다른 사람")));
        MaskingReport report = new MaskingReport();

        List<TimelineEvent> masked = masker.maskAll(events, List.of(), report).sessionEvents();

        assertThat(masked.get(0).summary()).isEqualTo("ls C:/Users/[USER]/project");
        assertThat(masked.get(2).summary()).isEqualTo("whoami → [USER]");
        assertThat(((EventDetail.Session) masked.get(2).detail()).attributes())
                .containsEntry("output", "[USER]\n[USER] 계정\nhongjr2 는 다른 사람");
        assertThat(report.counts()).containsKey("IDENTITY");
    }

    @Test
    void 흔한_계정_이름은_어디서나_지우지_않는다() {
        List<TimelineEvent> events = List.of(
                event(EventType.COMMAND_RUN, "cd /home/runner/work", Map.of("command", "cd /home/runner/work")),
                event(EventType.ASSISTANT_MESSAGE, "runner 설정과 user 테이블", Map.of("text", "runner 설정과 user 테이블")));

        List<TimelineEvent> masked = masker.maskAll(events, List.of(), new MaskingReport()).sessionEvents();

        assertThat(masked.get(0).summary()).isEqualTo("cd /home/[USER]/work");
        assertThat(masked.get(1).summary()).isEqualTo("runner 설정과 user 테이블");
    }

    @Test
    void 흔한_짧은_값은_기억하지_않아_다른_곳의_글을_망가뜨리지_않는다() {
        List<TimelineEvent> events = List.of(
                TimelineEvent.session(T, "s", EventType.FILE_WRITE, "Write .env", ".env",
                        Map.of("toolUseId", "w1", "content", "HOST=localhost\nPORT=8080\n")),
                event(EventType.ASSISTANT_MESSAGE, "localhost:8080 에서 확인하세요",
                        Map.of("text", "localhost:8080 에서 확인하세요")));

        List<TimelineEvent> masked = masker.maskAll(events, List.of(), new MaskingReport()).sessionEvents();

        assertThat(((EventDetail.Session) masked.get(0).detail()).attributes())
                .containsEntry("content", "HOST=[MASKED:ENV_VALUE]\nPORT=[MASKED:ENV_VALUE]\n");
        assertThat(masked.get(1).summary()).isEqualTo("localhost:8080 에서 확인하세요");
    }
}
