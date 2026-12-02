package dev.runfilm.ingest.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;

/** 공개된 rollout 형식으로 만든 fixture 기준. 실제 Codex 로그로는 검증하지 못했다. */
class CodexSessionParserTest {

    final CodexSessionParser parser = new CodexSessionParser(SessionParserProperties.defaults());

    SessionParseResult parseFixture() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/codex/rollout-basic.jsonl")) {
            assertThat(in).isNotNull();
            return parser.parse(in, "fallback");
        }
    }

    static Map<String, Object> attrs(TimelineEvent event) {
        return ((EventDetail.Session) event.detail()).attributes();
    }

    @Test
    void 사용자_메시지와_AI_작업을_이벤트로_만든다() throws IOException {
        SessionParseResult result = parseFixture();

        assertThat(result.sessionId()).isEqualTo("codex-sess-1");
        assertThat(result.events())
                .extracting(TimelineEvent::type, TimelineEvent::summary)
                .containsExactly(
                        tuple(EventType.USER_PROMPT, "로그인 API 만들어 줘"),
                        tuple(EventType.ASSISTANT_MESSAGE, "로그인 API를 만들겠습니다."),
                        tuple(EventType.FILE_WRITE, "Add src/main/java/demo/AuthController.java"),
                        tuple(EventType.FILE_EDIT, "Update README.md"),
                        tuple(EventType.TOOL_RESULT, "apply_patch · Success. Updated the following files:"),
                        tuple(EventType.COMMAND_RUN, "./gradlew test"),
                        tuple(EventType.TOOL_RESULT, "exit 1 · > Task :test FAILED"),
                        tuple(EventType.USER_PROMPT, "[사용자가 작업을 중단함]"),
                        tuple(EventType.USER_PROMPT, "테스트 실패 원인부터 찾아"),
                        tuple(EventType.COMMAND_RUN, "./gradlew test --tests AuthTest"),
                        tuple(EventType.TOOL_RESULT, "exit 0 · BUILD SUCCESSFUL in 12s"));
    }

    @Test
    void 패치를_파일별로_나누고_지운_줄과_넣은_줄을_담는다() throws IOException {
        List<TimelineEvent> events = parseFixture().events();

        assertThat(events.get(2).filePath()).isEqualTo("src/main/java/demo/AuthController.java");
        assertThat(attrs(events.get(2))).containsEntry("lineCount", 3)
                .containsEntry("content", "package demo;\n\nclass AuthController {}");
        assertThat(attrs(events.get(3)))
                .containsEntry("oldString", "# demo\nTODO")
                .containsEntry("newString", "# demo\n로그인 API");
    }

    @Test
    void 명령_결과에서_종료_코드를_읽는다() throws IOException {
        List<TimelineEvent> events = parseFixture().events();

        assertThat(attrs(events.get(6))).containsEntry("exitCode", 1).containsEntry("isError", true);
        assertThat(attrs(events.get(10))).containsEntry("exitCode", 0).containsEntry("isError", false);
    }

    @Test
    void user_message_이벤트가_없는_옛_로그는_response_item의_사용자_메시지를_쓴다() {
        String jsonl = """
                {"timestamp":"2026-11-30T10:00:00.000Z","type":"response_item","payload":{"type":"message","role":"user","content":[{"type":"input_text","text":"<user_instructions>규칙</user_instructions>"}]}}
                {"timestamp":"2026-11-30T10:00:01.000Z","type":"response_item","payload":{"type":"message","role":"user","content":[{"type":"input_text","text":"버그 고쳐 줘"}]}}
                """;

        List<TimelineEvent> events = parser.parse(
                new ByteArrayInputStream(jsonl.getBytes(StandardCharsets.UTF_8)), "fallback").events();

        assertThat(events).extracting(TimelineEvent::summary).containsExactly("버그 고쳐 줘");
    }
}
