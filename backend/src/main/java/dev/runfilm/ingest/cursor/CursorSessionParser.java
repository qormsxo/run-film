package dev.runfilm.ingest.cursor;

import static dev.runfilm.ingest.session.LogText.firstLine;
import static dev.runfilm.ingest.session.LogText.nullToEmpty;
import static dev.runfilm.ingest.session.LogText.putText;
import static dev.runfilm.ingest.session.LogText.relativize;
import static dev.runfilm.ingest.session.LogText.summaryOf;
import static dev.runfilm.ingest.session.LogText.text;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.runfilm.ingest.session.PromptText;
import dev.runfilm.ingest.session.SessionLogFormat;
import dev.runfilm.ingest.session.SessionLogParser;
import dev.runfilm.ingest.session.SessionParseException;
import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cursor 에이전트 대화 기록({@code ~/.cursor/projects/<프로젝트>/agent-transcripts/<id>/<id>.jsonl})을 읽는다.
 * 포맷 정리는 docs/log-formats.md 참고.
 *
 * <p>Claude Code 로그와 다른 점:
 * <ul>
 *   <li>시각은 사용자 메시지의 {@code <timestamp>}(분 단위)에만 있다. AI 출력은 직전 사용자 메시지 시각에서
 *       1ms씩 더해 순서만 지키고 {@code approxTime} 속성을 붙인다.</li>
 *   <li>도구 실행 결과가 없다. 명령의 성공·실패, 테스트 결과는 알 수 없다.</li>
 *   <li>AI 질문(AskQuestion)에 사용자가 고른 답은 기록되지 않는다. 질문만 남긴다.</li>
 *   <li>사용자가 멈춘 것은 {@code {"type":"turn_ended","status":"error","error":"User aborted request"}}로 남는다.</li>
 *   <li>프로젝트 경로가 없다. 명령의 working_directory 중 가장 짧은 것, 없으면 파일 경로들의 공통 상위 폴더를 기준으로 삼는다.</li>
 * </ul>
 */
@Component
public class CursorSessionParser implements SessionLogParser {

    private static final int MAX_WARNINGS = 20;

    private static final Pattern TIMESTAMP = Pattern.compile("<timestamp>(.*?)</timestamp>", Pattern.DOTALL);
    /** "Monday, Nov 9, 2026, 8:10 PM (UTC+9)" */
    private static final Pattern TIMESTAMP_VALUE = Pattern.compile(
            "(?:\\w+, )?(\\w{3}) (\\d{1,2}), (\\d{4}), (\\d{1,2}:\\d{2}) ([AP]M)(?: \\(UTC([+-]\\d{1,2}(?::\\d{2})?)?\\))?");
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("MMM d yyyy h:mm a", Locale.ENGLISH);
    private static final Pattern USER_QUERY = Pattern.compile("<user_query>\\s*(.*?)\\s*</user_query>", Pattern.DOTALL);
    /** user_query가 없을 때 걷어 낼 앱 컨텍스트 블록 */
    private static final Pattern CONTEXT_BLOCK = Pattern.compile("<([a-z_]+)>.*?</\\1>", Pattern.DOTALL);
    /** 기준 폴더를 고를 때 빼는 경로: Cursor가 프로젝트 밖에 두는 계획 파일 등 (~/.cursor/plans/...) */
    private static final Pattern APP_DIRECTORY = Pattern.compile("[\\\\/]\\.(?:cursor|claude|codex)[\\\\/]");

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SessionParserProperties properties;

    public CursorSessionParser(SessionParserProperties properties) {
        this.properties = properties;
    }

    @Override
    public SessionLogFormat format() {
        return SessionLogFormat.CURSOR;
    }

    @Override
    public SessionParseResult parse(InputStream in, String fallbackSessionId) {
        Context ctx = new Context();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        try {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                ctx.totalLines++;
                JsonNode node;
                try {
                    node = mapper.readTree(line);
                } catch (JacksonException e) {
                    ctx.invalid(lineNumber, "JSON 형식이 아닙니다");
                    continue;
                }
                handleLine(node, ctx);
            }
        } catch (IOException e) {
            throw new SessionParseException("Cursor 대화 기록을 읽는 중 오류가 났습니다", e);
        }
        return new SessionParseResult(fallbackSessionId, ctx.finish(fallbackSessionId), ctx.totalLines,
                ctx.invalidLines, ctx.warnings);
    }

    private void handleLine(JsonNode node, Context ctx) {
        if ("turn_ended".equals(text(node.get("type")))) {
            String status = nullToEmpty(text(node.get("status")));
            String error = nullToEmpty(text(node.get("error"))).toLowerCase(Locale.ROOT);
            if ("aborted".equals(status) || error.contains("abort")) {
                Map<String, Object> attributes = new LinkedHashMap<>();
                attributes.put("interrupted", true);
                ctx.add(ctx.nextTime(), EventType.USER_PROMPT, "[사용자가 작업을 중단함]", null, attributes);
            }
            return;
        }
        String role = text(node.get("role"));
        JsonNode message = node.get("message");
        JsonNode content = message == null ? null : message.get("content");
        if (role == null || content == null) {
            return;
        }
        if ("user".equals(role)) {
            handleUser(content, ctx);
        } else if ("assistant".equals(role) && content.isArray()) {
            for (JsonNode block : content) {
                String type = text(block.get("type"));
                if ("text".equals(type)) {
                    String text = text(block.get("text"));
                    if (text != null && !text.isBlank()) {
                        Map<String, Object> attributes = new LinkedHashMap<>();
                        putText(attributes, "text", text.strip(), properties.maxTextChars());
                        attributes.put("approxTime", true);
                        ctx.add(ctx.nextTime(), EventType.ASSISTANT_MESSAGE, summaryOf(text), null, attributes);
                    }
                } else if ("tool_use".equals(type)) {
                    handleToolUse(block, ctx);
                }
            }
        }
    }

    private void handleUser(JsonNode content, Context ctx) {
        String raw = joinText(content);
        if (raw.isBlank()) {
            return;
        }
        Matcher ts = TIMESTAMP.matcher(raw);
        Instant parsed = ts.find() ? parseTimestamp(ts.group(1).strip()) : null;

        Matcher query = USER_QUERY.matcher(raw);
        String text = query.find() ? query.group(1) : CONTEXT_BLOCK.matcher(raw).replaceAll("");
        text = text.strip();
        if (text.isEmpty()) {
            return;
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        putText(attributes, "text", text, properties.maxTextChars());
        PromptText prompt = PromptText.split(text);
        prompt.putInto(attributes, properties.maxTextChars());
        String summary = prompt.hasPasted() && prompt.ownText().isEmpty()
                ? "[붙여 넣은 글] " + summaryOf(prompt.pastedText())
                : summaryOf(prompt.hasPasted() ? prompt.ownText() : text);
        if (parsed == null) {
            attributes.put("approxTime", true);
        }
        ctx.add(ctx.promptTime(parsed), EventType.USER_PROMPT, summary, null, attributes);
    }

    private void handleToolUse(JsonNode block, Context ctx) {
        String tool = text(block.get("name"));
        if (tool == null) {
            return;
        }
        JsonNode input = block.get("input");
        if (input == null || !input.isObject()) {
            input = mapper.createObjectNode();
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("tool", tool);
        attributes.put("approxTime", true);
        String path = text(input.get("path"));
        EventType type;
        String summary;
        switch (tool) {
            case "Write" -> {
                type = EventType.FILE_WRITE;
                String contents = text(input.get("contents"));
                if (contents != null) {
                    attributes.put("lineCount", (int) contents.lines().count());
                    putText(attributes, "content", contents, properties.maxFileContentChars());
                }
                summary = null; // 경로를 상대 경로로 바꾼 뒤 정한다
            }
            case "StrReplace" -> {
                type = EventType.FILE_EDIT;
                putText(attributes, "oldString", text(input.get("old_string")), properties.maxFileContentChars());
                putText(attributes, "newString", text(input.get("new_string")), properties.maxFileContentChars());
                summary = null;
            }
            case "Shell" -> {
                type = EventType.COMMAND_RUN;
                String command = nullToEmpty(text(input.get("command")));
                putText(attributes, "command", command, properties.maxTextChars());
                putText(attributes, "description", text(input.get("description")), properties.maxTextChars());
                String workingDirectory = text(input.get("working_directory"));
                if (workingDirectory != null) {
                    ctx.workingDirectories.add(workingDirectory);
                }
                summary = firstLine(command);
                path = null;
            }
            case "AskQuestion" -> {
                type = EventType.TOOL_CALL;
                putText(attributes, "input", mapper.writeValueAsString(input), properties.maxTextChars());
                JsonNode questions = input.get("questions");
                String question = questions != null && questions.isArray() && !questions.isEmpty()
                        ? text(questions.get(0).get("prompt")) : null;
                summary = "질문 · " + firstLine(question != null ? question : nullToEmpty(text(input.get("title"))));
            }
            case "CreatePlan" -> {
                type = EventType.TOOL_CALL;
                putText(attributes, "input", nullToEmpty(text(input.get("plan"))), properties.maxTextChars());
                summary = "계획 제안 · " + firstLine(nullToEmpty(text(input.get("name"))));
            }
            default -> {
                type = EventType.TOOL_CALL;
                putText(attributes, "input", mapper.writeValueAsString(input), properties.maxTextChars());
                summary = null;
            }
        }
        ctx.add(ctx.nextTime(), type, summary, path, attributes);
    }

    private static String joinText(JsonNode content) {
        if (content.isString()) {
            return content.stringValue();
        }
        List<String> parts = new ArrayList<>();
        if (content.isArray()) {
            for (JsonNode block : content) {
                String text = text(block.get("text"));
                if (text != null) {
                    parts.add(text);
                }
            }
        }
        return String.join("\n", parts);
    }

    static Instant parseTimestamp(String value) {
        Matcher m = TIMESTAMP_VALUE.matcher(value);
        if (!m.find()) {
            return null;
        }
        try {
            LocalDateTime local = LocalDateTime.parse(
                    m.group(1) + " " + m.group(2) + " " + m.group(3) + " " + m.group(4) + " " + m.group(5), LOCAL_TIME);
            ZoneOffset offset = m.group(6) == null ? ZoneOffset.UTC : ZoneOffset.of(m.group(6));
            return local.toInstant(offset);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** 파일 경로들의 공통 상위 폴더 */
    static String commonDirectory(List<String> paths) {
        String common = null;
        for (String path : paths) {
            String normalized = path.replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            String dir = slash > 0 ? normalized.substring(0, slash) : "";
            if (common == null) {
                common = dir;
                continue;
            }
            while (!common.isEmpty() && !(dir.equalsIgnoreCase(common) || dir.regionMatches(true, 0, common + "/", 0, common.length() + 1))) {
                int cut = common.lastIndexOf('/');
                common = cut > 0 ? common.substring(0, cut) : "";
            }
        }
        return common == null || common.isEmpty() ? null : common;
    }

    private record Pending(Instant at, EventType type, String summary, String rawPath, Map<String, Object> attributes) {
    }

    private static final class Context {
        final List<Pending> pending = new ArrayList<>();
        final List<String> workingDirectories = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        Instant last;
        int totalLines;
        int invalidLines;

        void invalid(int lineNumber, String reason) {
            invalidLines++;
            if (warnings.size() < MAX_WARNINGS) {
                warnings.add(lineNumber + "번째 줄: " + reason);
            }
        }

        /** 사용자 메시지 시각. 분 단위라 앞 이벤트보다 이르면 앞 이벤트 바로 다음으로 민다. */
        Instant promptTime(Instant parsed) {
            if (parsed == null) {
                return nextTime();
            }
            last = last == null || parsed.isAfter(last) ? parsed : last.plusMillis(1);
            return last;
        }

        Instant nextTime() {
            last = last == null ? Instant.EPOCH : last.plusMillis(1);
            return last;
        }

        void add(Instant at, EventType type, String summary, String rawPath, Map<String, Object> attributes) {
            pending.add(new Pending(at, type, summary, rawPath, attributes));
        }

        List<TimelineEvent> finish(String sessionId) {
            String root = workingDirectories.stream()
                    .min((a, b) -> Integer.compare(a.length(), b.length()))
                    .orElseGet(() -> commonDirectory(pending.stream()
                            .map(Pending::rawPath)
                            .filter(p -> p != null && !p.isBlank() && !APP_DIRECTORY.matcher(p).find())
                            .toList()));
            List<TimelineEvent> events = new ArrayList<>(pending.size());
            for (Pending p : pending) {
                String path = relativize(p.rawPath(), root);
                String summary = p.summary();
                if (summary == null) {
                    summary = p.attributes().get("tool") + (path == null ? "" : " " + path);
                }
                // 읽기·검색 경로는 기준 폴더를 찾는 데만 쓰고, 이벤트의 filePath는 파일을 바꾼 경우에만 둔다
                boolean changesFile = p.type() == EventType.FILE_WRITE || p.type() == EventType.FILE_EDIT
                        || "Delete".equals(p.attributes().get("tool"));
                events.add(TimelineEvent.session(p.at(), sessionId, p.type(), summary, changesFile ? path : null,
                        p.attributes()));
            }
            return events;
        }
    }
}
