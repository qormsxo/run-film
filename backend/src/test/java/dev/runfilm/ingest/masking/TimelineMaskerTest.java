package dev.runfilm.ingest.masking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.ChangeType;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;

class TimelineMaskerTest {

    static final Instant T = Instant.parse("2026-11-30T10:00:00Z");
    static final String TOKEN = "ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8";

    final TimelineMasker masker = new TimelineMasker();

    static TimelineEvent event(EventType type, String filePath, Map<String, Object> attrs) {
        return TimelineEvent.session(T, "s", type, "요약 " + attrs.getOrDefault("command", ""), filePath, attrs);
    }

    static Map<String, Object> attrs(TimelineEvent e) {
        return ((EventDetail.Session) e.detail()).attributes();
    }

    @Test
    void 모든_문자열_속성과_요약을_가리고_다른_값은_유지한다() {
        TimelineEvent prompt = event(EventType.USER_PROMPT, null, Map.of(
                "text", "토큰은 " + TOKEN + " 이야", "lineCount", 3, "interrupted", false));
        MaskingReport report = new MaskingReport();

        TimelineEvent masked = masker.maskSessionEvents(List.of(prompt), report).getFirst();

        assertThat(attrs(masked))
                .containsEntry("text", "토큰은 [MASKED:GITHUB_TOKEN] 이야")
                .containsEntry("lineCount", 3)
                .containsEntry("interrupted", false);
        assertThat(masked.occurredAt()).isEqualTo(T);
        assertThat(report.total()).isEqualTo(1);
    }

    @Test
    void env_파일_쓰기와_수정은_모든_값을_가린다() {
        TimelineEvent write = event(EventType.FILE_WRITE, "backend/.env",
                Map.of("toolUseId", "t1", "content", "DB_HOST=db\nDB_PASSWORD=hunter22\n"));
        TimelineEvent edit = event(EventType.FILE_EDIT, ".env.local",
                Map.of("toolUseId", "t2", "oldString", "PORT=8080", "newString", "PORT=9090"));

        List<TimelineEvent> masked = masker.maskSessionEvents(List.of(write, edit), new MaskingReport());

        assertThat(attrs(masked.get(0))).containsEntry("content",
                "DB_HOST=[MASKED:ENV_VALUE]\nDB_PASSWORD=[MASKED:ENV_VALUE]\n");
        assertThat(attrs(masked.get(1)))
                .containsEntry("oldString", "PORT=[MASKED:ENV_VALUE]")
                .containsEntry("newString", "PORT=[MASKED:ENV_VALUE]");
    }

    @Test
    void env_파일이_아닌_코드의_대입문은_그대로_둔다() {
        TimelineEvent write = event(EventType.FILE_WRITE, "src/Config.java",
                Map.of("toolUseId", "t1", "content", "int PORT=8080;\nString host = env.get(\"HOST\");"));

        TimelineEvent masked = masker.maskSessionEvents(List.of(write), new MaskingReport()).getFirst();

        assertThat(attrs(masked)).containsEntry("content", "int PORT=8080;\nString host = env.get(\"HOST\");");
    }

    @Test
    void env_파일을_읽은_명령과_도구의_결과를_모두_가린다() {
        List<TimelineEvent> events = List.of(
                event(EventType.COMMAND_RUN, null, Map.of("toolUseId", "c1", "command", "cat backend/.env")),
                event(EventType.TOOL_RESULT, null, Map.of("toolUseId", "c1", "output", "HOST=db\nSECRET_SAUCE=xyz")),
                event(EventType.TOOL_CALL, null, Map.of("toolUseId", "r1", "input", "{\"file_path\":\"/w/.env.production\"}")),
                event(EventType.TOOL_RESULT, null, Map.of("toolUseId", "r1", "output", "1\tREGION=ap-northeast-2")),
                event(EventType.COMMAND_RUN, null, Map.of("toolUseId", "c2", "command", "cat README.md")),
                event(EventType.TOOL_RESULT, null, Map.of("toolUseId", "c2", "output", "MODE=demo")));

        List<TimelineEvent> masked = masker.maskSessionEvents(events, new MaskingReport());

        assertThat(attrs(masked.get(1))).containsEntry("output", "HOST=[MASKED:ENV_VALUE]\nSECRET_SAUCE=[MASKED:ENV_VALUE]");
        assertThat((String) attrs(masked.get(3)).get("output")).doesNotContain("ap-northeast-2");
        assertThat(attrs(masked.get(5))).containsEntry("output", "MODE=demo");
    }

    @Test
    void 커밋_메시지와_patch를_가리고_env_파일_patch는_모든_값을_가린다() {
        GitCommit commit = new GitCommit("a".repeat(40), List.of(), "Tester", T, T, ZoneOffset.UTC,
                "fix: 토큰 " + TOKEN + " 교체", List.of(
                new GitFileChange(ChangeType.MODIFIED, "src/App.java", null, 1, 1, false,
                        "@@ -1 +1 @@\n-String key = \"old-secret-1\";\n+String apiKey = \"" + TOKEN + "\";", false),
                new GitFileChange(ChangeType.ADDED, "deploy/.env", null, 1, 0, false,
                        "@@ -0,0 +1 @@\n+REGION=ap-northeast-2", false)),
                List.of(), List.of());
        MaskingReport report = new MaskingReport();

        GitCommit masked = masker.maskCommits(List.of(commit), report).getFirst();

        assertThat(masked.message()).isEqualTo("fix: 토큰 [MASKED:GITHUB_TOKEN] 교체");
        assertThat(masked.files().get(0).patch()).doesNotContain(TOKEN).contains("[MASKED:GITHUB_TOKEN]");
        assertThat(masked.files().get(1).patch()).isEqualTo("@@ -0,0 +1 @@\n+REGION=[MASKED:ENV_VALUE]");
        assertThat(masked.sha()).isEqualTo(commit.sha());
        assertThat(masked.files().get(0).insertions()).isEqualTo(1);
        assertThat(report.total()).isEqualTo(3);
    }

    @Test
    void env_파일_판별() {
        assertThat(TimelineMasker.isEnvFile(".env")).isTrue();
        assertThat(TimelineMasker.isEnvFile("backend/.env.local")).isTrue();
        assertThat(TimelineMasker.isEnvFile("C:\\app\\prod.env")).isTrue();
        assertThat(TimelineMasker.isEnvFile(".env.example")).isTrue();
        assertThat(TimelineMasker.isEnvFile("src/environment.ts")).isFalse();
        assertThat(TimelineMasker.isEnvFile("docs/env.md")).isFalse();
        assertThat(TimelineMasker.isEnvFile(null)).isFalse();
    }
}
