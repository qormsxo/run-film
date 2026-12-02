package dev.runfilm.ingest.cursor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;

class CursorSessionParserTest {

    final CursorSessionParser parser = new CursorSessionParser(SessionParserProperties.defaults());

    SessionParseResult parseFixture() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/cursor/transcript-basic.jsonl")) {
            assertThat(in).isNotNull();
            return parser.parse(in, "transcript-1");
        }
    }

    static Map<String, Object> attrs(TimelineEvent event) {
        return ((EventDetail.Session) event.detail()).attributes();
    }

    @Test
    void 사용자_메시지와_AI_작업을_순서대로_이벤트로_만든다() throws IOException {
        assertThat(parseFixture().events())
                .extracting(TimelineEvent::type, TimelineEvent::summary)
                .containsExactly(
                        tuple(EventType.USER_PROMPT, "로그인 API 만들어 줘. 비밀번호는 bcrypt로"),
                        tuple(EventType.ASSISTANT_MESSAGE, "로그인 API를 만들겠습니다."),
                        tuple(EventType.TOOL_CALL, "Read build.gradle"),
                        tuple(EventType.FILE_WRITE, "Write src/main/java/demo/AuthController.java"),
                        tuple(EventType.COMMAND_RUN, "./gradlew test"),
                        tuple(EventType.USER_PROMPT, "아니 세션 말고 JWT로 바꿔"),
                        tuple(EventType.FILE_EDIT, "StrReplace src/main/java/demo/AuthController.java"),
                        tuple(EventType.TOOL_CALL, "질문 · 토큰 만료 시간은?"),
                        tuple(EventType.USER_PROMPT, "[사용자가 작업을 중단함]"),
                        tuple(EventType.USER_PROMPT, "테스트 돌려서 확인해 줘"));
    }

    @Test
    void 사용자_메시지의_timestamp를_쓰고_AI_출력은_그_뒤로_순서만_맞춘다() throws IOException {
        List<TimelineEvent> events = parseFixture().events();

        assertThat(events.getFirst().occurredAt()).isEqualTo(Instant.parse("2026-11-09T11:07:00Z"));
        assertThat(events.get(1).occurredAt()).isEqualTo(Instant.parse("2026-11-09T11:07:00.001Z"));
        assertThat(attrs(events.get(1))).containsEntry("approxTime", true);
        // 같은 분에 온 두 번째 메시지도 앞 이벤트보다 뒤에 놓인다
        assertThat(events.get(5).occurredAt()).isAfter(events.get(4).occurredAt());
        assertThat(events.getLast().occurredAt()).isEqualTo(Instant.parse("2026-11-09T11:10:00Z"));
        for (int i = 1; i < events.size(); i++) {
            assertThat(events.get(i).occurredAt()).isAfter(events.get(i - 1).occurredAt());
        }
    }

    @Test
    void 명령의_working_directory를_기준으로_경로를_바꾸고_파일을_바꾼_이벤트에만_경로를_둔다() throws IOException {
        List<TimelineEvent> events = parseFixture().events();

        assertThat(events.get(3).filePath()).isEqualTo("src/main/java/demo/AuthController.java");
        assertThat(events.get(2).filePath()).isNull(); // Read
        assertThat(attrs(events.get(3))).containsEntry("lineCount", 3);
        assertThat(attrs(events.get(6)))
                .containsEntry("oldString", "class AuthController {}")
                .containsEntry("newString", "class AuthController { Jwt jwt; }");
    }

    @Test
    void 사용_한도_같은_다른_오류는_중단으로_보지_않고_깨진_줄은_센다() throws IOException {
        SessionParseResult result = parseFixture();

        assertThat(result.events()).filteredOn(e -> e.summary().startsWith("[사용자가")).hasSize(1);
        assertThat(result.invalidLines()).isEqualTo(1);
        assertThat(result.sessionId()).isEqualTo("transcript-1");
    }

    @Test
    void 시각_문자열을_읽는다() {
        assertThat(CursorSessionParser.parseTimestamp("Saturday, Nov 7, 2026, 10:57 AM (UTC+9)"))
                .isEqualTo(Instant.parse("2026-11-07T01:57:00Z"));
        assertThat(CursorSessionParser.parseTimestamp("Monday, Nov 9, 2026, 12:05 AM (UTC)"))
                .isEqualTo(Instant.parse("2026-11-09T00:05:00Z"));
        assertThat(CursorSessionParser.parseTimestamp("Monday, Nov 9, 2026, 8:10 PM (UTC-05:30)"))
                .isEqualTo(Instant.parse("2026-11-10T01:40:00Z"));
        assertThat(CursorSessionParser.parseTimestamp("어제")).isNull();
    }

    @Test
    void working_directory가_없으면_파일_경로의_공통_폴더를_쓴다() {
        assertThat(CursorSessionParser.commonDirectory(List.of(
                "e:\\work\\demo\\src\\A.java", "e:\\work\\demo\\README.md", "E:\\work\\demo\\src\\b\\B.java")))
                .isEqualTo("e:/work/demo");
        assertThat(CursorSessionParser.commonDirectory(List.of())).isNull();
    }
}
