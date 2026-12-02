package dev.runfilm.ingest.claudecode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.session.SessionParseException;
import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.git.route.RouteFramework;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventSource;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.ingest.timeline.TimelineMerger;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeCodeSessionParserTest {

    static final String FIXTURE = "/fixtures/claudecode/session-basic.jsonl";

    final ClaudeCodeSessionParser parser = new ClaudeCodeSessionParser(SessionParserProperties.defaults());

    static Instant at(String time) {
        return Instant.parse("2026-11-30T10:" + time + "Z");
    }

    SessionParseResult parseFixture(ClaudeCodeSessionParser p) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(FIXTURE)) {
            assertThat(in).as("fixture " + FIXTURE).isNotNull();
            return p.parse(in, "fallback");
        }
    }

    SessionParseResult parseFixture() throws IOException {
        return parseFixture(parser);
    }

    static SessionParseResult parse(ClaudeCodeSessionParser p, String jsonl) {
        return p.parse(new ByteArrayInputStream(jsonl.getBytes(StandardCharsets.UTF_8)), "fallback");
    }

    static Map<String, Object> attrs(TimelineEvent event) {
        return ((EventDetail.Session) event.detail()).attributes();
    }

    @Nested
    class 골든_파일 {

        @Test
        void 사람의_작업_흐름을_순서대로_이벤트로_만든다() throws IOException {
            SessionParseResult result = parseFixture();

            assertThat(result.events())
                    .extracting(TimelineEvent::type, TimelineEvent::summary)
                    .containsExactly(
                            tuple(EventType.USER_PROMPT, "로그인 API 만들어 줘"),
                            tuple(EventType.ASSISTANT_MESSAGE, "로그인 API를 만들겠습니다."),
                            tuple(EventType.FILE_WRITE, "Write src/main/java/demo/AuthController.java"),
                            tuple(EventType.TOOL_RESULT, "생성 · src/main/java/demo/AuthController.java"),
                            tuple(EventType.COMMAND_RUN, "./gradlew test"),
                            tuple(EventType.TOOL_RESULT, "exit 1 · > Task :test FAILED"),
                            tuple(EventType.FILE_EDIT, "Edit src/main/java/demo/AuthService.java"),
                            tuple(EventType.TOOL_RESULT, "수정 · src/main/java/demo/AuthService.java"),
                            tuple(EventType.COMMAND_RUN, "./gradlew test"),
                            tuple(EventType.TOOL_RESULT, "exit 0 · BUILD SUCCESSFUL in 12s"),
                            tuple(EventType.FILE_WRITE, "Write README.md"),
                            tuple(EventType.TOOL_RESULT, "거부됨 · Write"),
                            tuple(EventType.USER_PROMPT, "[사용자가 작업을 중단함]"),
                            tuple(EventType.USER_PROMPT, "README는 내가 쓸게. 대신 커밋해 줘"),
                            tuple(EventType.TOOL_CALL, "mcp__docs__search"),
                            tuple(EventType.TOOL_RESULT, "mcp__docs__search · 검색 결과 A"),
                            tuple(EventType.USER_PROMPT, "/review PR 12 보안 위주로"));
        }

        @Test
        void 세션_정보와_줄_통계를_담는다() throws IOException {
            SessionParseResult result = parseFixture();

            assertThat(result.sessionId()).isEqualTo("sess-1");
            assertThat(result.events()).allSatisfy(e -> {
                assertThat(e.source()).isEqualTo(EventSource.SESSION);
                assertThat(e.sessionId()).isEqualTo("sess-1");
            });
            assertThat(result.totalLines()).isEqualTo(28);
            assertThat(result.invalidLines()).isEqualTo(2);
            assertThat(result.warnings()).hasSize(2)
                    .anySatisfy(w -> assertThat(w).contains("JSON"))
                    .anySatisfy(w -> assertThat(w).contains("timestamp"));
        }

        @Test
        void 원본_timestamp를_그대로_쓴다() throws IOException {
            List<TimelineEvent> events = parseFixture().events();

            assertThat(events.getFirst().occurredAt()).isEqualTo(at("00:00.000"));
            assertThat(events.getLast().occurredAt()).isEqualTo(at("02:00.000"));
        }

        @Test
        void 프롬프트_원문을_담는다() throws IOException {
            TimelineEvent prompt = parseFixture().events().getFirst();

            assertThat(attrs(prompt)).containsEntry("text", "로그인 API 만들어 줘\n비밀번호는 bcrypt로");
        }

        @Test
        void 파일_쓰기는_저장소_기준_경로와_내용을_담는다() throws IOException {
            TimelineEvent write = parseFixture().events().get(2);

            assertThat(write.filePath()).isEqualTo("src/main/java/demo/AuthController.java");
            assertThat(attrs(write))
                    .containsEntry("tool", "Write")
                    .containsEntry("toolUseId", "toolu_1")
                    .containsEntry("lineCount", 8)
                    .doesNotContainKey("contentTruncated");
            assertThat((String) attrs(write).get("content")).contains("@PostMapping(\"/login\")");
        }

        @Test
        void 파일_수정은_바꾸기_전후_문자열을_담는다() throws IOException {
            TimelineEvent edit = parseFixture().events().get(6);

            assertThat(edit.filePath()).isEqualTo("src/main/java/demo/AuthService.java");
            assertThat(attrs(edit))
                    .containsEntry("oldString", "return false;")
                    .containsEntry("newString", "return encoder.matches(raw, hash);")
                    .doesNotContainKey("replaceAll");
        }

        @Test
        void 명령_실행은_명령과_설명을_담는다() throws IOException {
            TimelineEvent command = parseFixture().events().get(4);

            assertThat(command.filePath()).isNull();
            assertThat(attrs(command))
                    .containsEntry("tool", "Bash")
                    .containsEntry("command", "./gradlew test\n# 전체 테스트")
                    .containsEntry("description", "Run tests");
        }

        @Test
        void 명령_결과에서_종료_코드를_읽는다() throws IOException {
            List<TimelineEvent> events = parseFixture().events();
            TimelineEvent failed = events.get(5);
            TimelineEvent passed = events.get(9);

            assertThat(attrs(failed))
                    .containsEntry("toolUseId", "toolu_2")
                    .containsEntry("tool", "Bash")
                    .containsEntry("isError", true)
                    .containsEntry("exitCode", 1);
            assertThat((String) attrs(failed).get("output")).contains("1 failed");

            assertThat(attrs(passed))
                    .containsEntry("isError", false)
                    .containsEntry("exitCode", 0);
        }

        @Test
        void 파일_도구_결과는_대상_파일과_생성_여부를_담는다() throws IOException {
            TimelineEvent created = parseFixture().events().get(3);

            assertThat(created.filePath()).isEqualTo("src/main/java/demo/AuthController.java");
            assertThat(attrs(created)).containsEntry("writeType", "create").containsEntry("isError", false);
        }

        @Test
        void 사용자가_거부한_도구_호출과_중단을_표시한다() throws IOException {
            List<TimelineEvent> events = parseFixture().events();
            TimelineEvent rejected = events.get(11);
            TimelineEvent interrupted = events.get(12);

            assertThat(attrs(rejected))
                    .containsEntry("rejected", true)
                    .containsEntry("isError", true)
                    .doesNotContainKey("exitCode");
            assertThat(rejected.filePath()).isEqualTo("README.md");
            assertThat(attrs(interrupted)).containsEntry("interrupted", true);
        }

        @Test
        void 그_밖의_도구는_입력을_JSON으로_담고_결과_블록을_합친다() throws IOException {
            List<TimelineEvent> events = parseFixture().events();

            assertThat(attrs(events.get(14))).containsEntry("input", "{\"query\":\"spring security\"}");
            assertThat(attrs(events.get(15))).containsEntry("output", "검색 결과 A\n검색 결과 B");
        }

        @Test
        void 슬래시_명령은_명령_이름과_인자를_따로_담는다() throws IOException {
            TimelineEvent command = parseFixture().events().getLast();

            assertThat(attrs(command))
                    .containsEntry("command", "/review")
                    .containsEntry("commandArgs", "PR 12 보안 위주로");
        }

        @Test
        void 모델의_내부_추론은_저장하지_않는다() throws IOException {
            assertThat(parseFixture().events())
                    .noneSatisfy(e -> assertThat(attrs(e).values()).anySatisfy(v -> assertThat(v).isEqualTo("내부 추론")));
        }
    }

    @Nested
    class 걸러_내기 {

        @Test
        void 시스템이_끼워_넣은_프롬프트와_오류_압축_줄은_무시한다() throws IOException {
            List<String> summaries = parseFixture().events().stream().map(TimelineEvent::summary).toList();

            assertThat(summaries).noneMatch(s -> s.contains("internal")
                    || s.contains("task-id")
                    || s.equals("ok")
                    || s.contains("API Error")
                    || s.contains("continued from a previous"));
        }

        @Test
        void 같은_uuid의_줄은_한_번만_센다() throws IOException {
            long prompts = parseFixture().events().stream()
                    .filter(e -> e.summary().equals("로그인 API 만들어 줘"))
                    .count();

            assertThat(prompts).isEqualTo(1);
        }

        @Test
        void 붙여_넣은_글만_있으면_표시를_붙여_요약한다() {
            String jsonl = """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","origin":{"kind":"human"},"message":{"role":"user","content":"\\n\\n<pasted_content id=\\"1\\">\\n요구사항 첫 줄\\n둘째 줄\\n</pasted_content>"}}
                    """;

            TimelineEvent prompt = parse(parser, jsonl).events().getFirst();

            assertThat(prompt.summary()).isEqualTo("[붙여 넣은 글] 요구사항 첫 줄");
            assertThat(attrs(prompt))
                    .containsEntry("ownText", "")
                    .containsEntry("pastedText", "요구사항 첫 줄\n둘째 줄")
                    .containsEntry("pastedCount", 1);
        }

        @Test
        void 직접_쓴_글과_붙여_넣은_글을_나눈다() {
            String jsonl = """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","origin":{"kind":"human"},"message":{"role":"user","content":"아니 이 에러부터 봐\\n<pasted_content id=\\"a\\">\\nNullPointerException at Foo\\n</pasted_content id=\\"a\\">\\n원인 찾아서 고쳐 줘"}}
                    """;

            TimelineEvent prompt = parse(parser, jsonl).events().getFirst();

            assertThat(prompt.summary()).isEqualTo("아니 이 에러부터 봐");
            assertThat(attrs(prompt))
                    .containsEntry("ownText", "아니 이 에러부터 봐\n\n원인 찾아서 고쳐 줘")
                    .containsEntry("pastedText", "NullPointerException at Foo");
        }

        @Test
        void 붙여_넣은_글이_없으면_나눈_속성을_넣지_않는다() {
            String jsonl = """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","message":{"role":"user","content":"테스트 고쳐 줘"}}
                    """;

            assertThat(attrs(parse(parser, jsonl).events().getFirst())).doesNotContainKeys("ownText", "pastedText");
        }

        @Test
        void origin이_없는_구버전_프롬프트도_받는다() {
            String jsonl = """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","message":{"role":"user","content":"테스트 고쳐 줘"}}
                    """;

            assertThat(parse(parser, jsonl).events())
                    .extracting(TimelineEvent::type, TimelineEvent::summary)
                    .containsExactly(tuple(EventType.USER_PROMPT, "테스트 고쳐 줘"));
        }
    }

    @Nested
    class 서브에이전트 {

        static final String SIDECHAIN = """
                {"type":"user","uuid":"s1","isSidechain":true,"agentId":"agent-7","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","cwd":"/work/demo","message":{"role":"user","content":"src 아래 컨트롤러를 모두 찾아라"}}
                {"type":"assistant","uuid":"s2","isSidechain":true,"agentId":"agent-7","timestamp":"2026-11-30T10:00:01Z","sessionId":"s","cwd":"/work/demo","message":{"id":"m","role":"assistant","content":[{"type":"tool_use","id":"t1","name":"Grep","input":{"pattern":"@RestController"}}]}}
                {"type":"user","uuid":"s3","isSidechain":true,"agentId":"agent-7","timestamp":"2026-11-30T10:00:02Z","sessionId":"s","cwd":"/work/demo","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","content":"src/A.java"}]}}
                """;

        @Test
        void 작업_지시_프롬프트는_빼고_도구_호출에_서브에이전트_표시를_붙인다() {
            List<TimelineEvent> events = parse(parser, SIDECHAIN).events();

            assertThat(events).extracting(TimelineEvent::type)
                    .containsExactly(EventType.TOOL_CALL, EventType.TOOL_RESULT);
            assertThat(events).allSatisfy(e -> assertThat(attrs(e))
                    .containsEntry("sidechain", true)
                    .containsEntry("agentId", "agent-7"));
        }
    }

    @Nested
    class 길이_제한과_입력 {

        @Test
        void 설정보다_긴_텍스트는_자르고_표시한다() throws IOException {
            ClaudeCodeSessionParser strict = new ClaudeCodeSessionParser(new SessionParserProperties(5, 10, 6));
            List<TimelineEvent> events = parseFixture(strict).events();

            assertThat(attrs(events.get(0)))
                    .containsEntry("text", "로그인 A")
                    .containsEntry("textTruncated", true);
            assertThat(attrs(events.get(2)))
                    .containsEntry("content", "package de")
                    .containsEntry("contentTruncated", true)
                    .containsEntry("lineCount", 8);
            assertThat(attrs(events.get(5)))
                    .containsEntry("output", "Exit c")
                    .containsEntry("outputTruncated", true)
                    .containsEntry("exitCode", 1);
        }

        @Test
        void 파일로_읽으면_sessionId가_없을_때_파일_이름을_쓴다(@TempDir Path dir) throws IOException {
            Path file = Files.writeString(dir.resolve("abc-123.jsonl"), """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","message":{"role":"user","content":"안녕"}}
                    """);

            SessionParseResult result = parser.parse(file);

            assertThat(result.sessionId()).isEqualTo("abc-123");
            assertThat(result.events()).singleElement()
                    .extracting(TimelineEvent::sessionId).isEqualTo("abc-123");
        }

        @Test
        void 빈_파일은_빈_결과() {
            SessionParseResult result = parse(parser, "");

            assertThat(result.events()).isEmpty();
            assertThat(result.totalLines()).isZero();
            assertThat(result.sessionId()).isEqualTo("fallback");
        }

        @Test
        void 없는_파일은_예외(@TempDir Path dir) {
            assertThatThrownBy(() -> parser.parse(dir.resolve("missing.jsonl")))
                    .isInstanceOf(SessionParseException.class)
                    .hasMessageContaining("missing.jsonl");
        }

        @Test
        void 세션_중에_cwd가_하위_디렉터리로_바뀌어도_처음_cwd_기준으로_경로를_맞춘다() {
            String jsonl = """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","cwd":"E:\\\\work\\\\app","message":{"role":"user","content":"시작"}}
                    {"type":"assistant","uuid":"a1","timestamp":"2026-11-30T10:00:01Z","sessionId":"s","cwd":"E:\\\\work\\\\app\\\\backend","message":{"id":"m","role":"assistant","content":[{"type":"tool_use","id":"t1","name":"Write","input":{"file_path":"E:\\\\work\\\\app\\\\backend\\\\src\\\\A.java","content":"x"}}]}}
                    {"type":"assistant","uuid":"a2","timestamp":"2026-11-30T10:00:02Z","sessionId":"s","cwd":"E:\\\\work\\\\app\\\\backend","message":{"id":"m","role":"assistant","content":[{"type":"tool_use","id":"t2","name":"Edit","input":{"file_path":"E:\\\\work\\\\app\\\\README.md","old_string":"a","new_string":"b"}}]}}
                    """;

            assertThat(parse(parser, jsonl).events())
                    .extracting(TimelineEvent::filePath)
                    .containsExactly(null, "backend/src/A.java", "README.md");
        }

        @Test
        void Windows_경로도_작업_디렉터리_기준으로_바꾼다() {
            assertThat(ClaudeCodeSessionParser.relativize("E:\\dev2\\run film\\docs\\PLAN.md", "E:\\dev2\\run film"))
                    .isEqualTo("docs/PLAN.md");
            assertThat(ClaudeCodeSessionParser.relativize("e:\\DEV2\\run film\\a.txt", "E:\\dev2\\run film\\"))
                    .isEqualTo("a.txt");
            assertThat(ClaudeCodeSessionParser.relativize("C:\\other\\b.txt", "E:\\dev2\\run film"))
                    .isEqualTo("C:/other/b.txt");
            assertThat(ClaudeCodeSessionParser.relativize("/work/demo2/x", "/work/demo"))
                    .isEqualTo("/work/demo2/x");
            assertThat(ClaudeCodeSessionParser.relativize(null, "/work")).isNull();
        }
    }

    @Test
    void 커밋과_합치면_세션_흐름_사이에_커밋이_들어간다() throws IOException {
        ApiRoute login = new ApiRoute("POST", "/api/auth/login", RouteFramework.SPRING,
                "src/main/java/demo/AuthController.java");
        GitCommit commit = new GitCommit("f".repeat(40), List.of(), "Tester", at("00:47.000"), at("00:47.000"),
                ZoneOffset.UTC, "feat: 로그인 API", List.of(), List.of(login), List.of());

        List<TimelineEvent> timeline = new TimelineMerger().merge(parseFixture().events(), List.of(commit));

        assertThat(timeline).hasSize(18);
        assertThat(timeline.subList(9, 12))
                .extracting(TimelineEvent::type, TimelineEvent::summary)
                .containsExactly(
                        tuple(EventType.TOOL_RESULT, "exit 0 · BUILD SUCCESSFUL in 12s"),
                        tuple(EventType.COMMIT, "fffffff feat: 로그인 API"),
                        tuple(EventType.FILE_WRITE, "Write README.md"));
    }

    @Nested
    class 사용자_결정 {

        static final String ASK = """
                {"type":"assistant","uuid":"a1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","message":{"role":"assistant","content":[{"type":"tool_use","id":"t1","name":"AskUserQuestion","input":{"questions":[{"question":"인증 방식은?","options":[{"label":"JWT"},{"label":"세션"}]}]}}]}}
                """;

        @Test
        void AI_질문에_고른_답을_USER_ANSWER로_낸다() {
            String jsonl = ASK + """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:05Z","sessionId":"s","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","content":"User has answered your questions: \\"인증 방식은?\\"=\\"세션\\". You can now continue with the user's answers in mind."}]}}
                    """;

            List<TimelineEvent> events = parse(parser, jsonl).events();

            assertThat(events).extracting(TimelineEvent::type, TimelineEvent::summary).containsExactly(
                    tuple(EventType.TOOL_CALL, "질문 · 인증 방식은?"),
                    tuple(EventType.USER_ANSWER, "선택 · 세션"));
            assertThat(attrs(events.get(1)))
                    .containsEntry("answerKind", "QUESTION")
                    .containsEntry("answer", "인증 방식은? → 세션");
        }

        @Test
        void 질문을_거부하면_답하지_않음으로_남긴다() {
            String jsonl = ASK + """
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:05Z","sessionId":"s","toolUseResult":"User rejected tool use","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","is_error":true,"content":"The user doesn't want to proceed with this tool use. To tell you how to proceed, the user said:\\n둘 다 아니고 OAuth로 해"}]}}
                    """;

            TimelineEvent answer = parse(parser, jsonl).events().get(1);

            assertThat(answer.type()).isEqualTo(EventType.USER_ANSWER);
            assertThat(answer.summary()).isEqualTo("질문에 답하지 않음 · 둘 다 아니고 OAuth로 해");
            assertThat(attrs(answer)).containsEntry("declined", true).containsEntry("reason", "둘 다 아니고 OAuth로 해");
        }

        @Test
        void 계획_승인과_반려를_구분한다() {
            String jsonl = """
                    {"type":"assistant","uuid":"a1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","message":{"role":"assistant","content":[{"type":"tool_use","id":"p1","name":"ExitPlanMode","input":{"plan":"# 계획\\n1. 캐시 추가"}}]}}
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:05Z","sessionId":"s","toolUseResult":"User rejected tool use","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"p1","is_error":true,"content":"The user doesn't want to proceed with this tool use. To tell you how to proceed, the user said:\\n캐시 말고 쿼리부터 고쳐"}]}}
                    {"type":"assistant","uuid":"a2","timestamp":"2026-11-30T10:01:00Z","sessionId":"s","message":{"role":"assistant","content":[{"type":"tool_use","id":"p2","name":"ExitPlanMode","input":{"plan":"# 계획\\n1. 쿼리 개선"}}]}}
                    {"type":"user","uuid":"u2","timestamp":"2026-11-30T10:01:05Z","sessionId":"s","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"p2","content":"User has approved your plan. You can now start coding."}]}}
                    """;

            List<TimelineEvent> events = parse(parser, jsonl).events();

            assertThat(events).extracting(TimelineEvent::type, TimelineEvent::summary).containsExactly(
                    tuple(EventType.TOOL_CALL, "계획 제안 · 계획"),
                    tuple(EventType.USER_ANSWER, "계획 반려 · 캐시 말고 쿼리부터 고쳐"),
                    tuple(EventType.TOOL_CALL, "계획 제안 · 계획"),
                    tuple(EventType.USER_ANSWER, "계획 승인"));
            assertThat(attrs(events.get(1))).containsEntry("approved", false);
            assertThat(attrs(events.get(3))).containsEntry("approved", true);
        }

        @Test
        void 도구를_거부하며_남긴_말을_이유로_담는다() {
            String jsonl = """
                    {"type":"assistant","uuid":"a1","timestamp":"2026-11-30T10:00:00Z","sessionId":"s","message":{"role":"assistant","content":[{"type":"tool_use","id":"b1","name":"Bash","input":{"command":"rm -rf build"}}]}}
                    {"type":"user","uuid":"u1","timestamp":"2026-11-30T10:00:05Z","sessionId":"s","toolUseResult":"User rejected tool use","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"b1","is_error":true,"content":"The user doesn't want to proceed with this tool use. To tell you how to proceed, the user said:\\n지우지 말고 원인부터 찾아"}]}}
                    """;

            TimelineEvent result = parse(parser, jsonl).events().get(1);

            assertThat(result.summary()).isEqualTo("거부됨 · Bash · 지우지 말고 원인부터 찾아");
            assertThat(attrs(result)).containsEntry("rejectionReason", "지우지 말고 원인부터 찾아");
        }
    }
}
