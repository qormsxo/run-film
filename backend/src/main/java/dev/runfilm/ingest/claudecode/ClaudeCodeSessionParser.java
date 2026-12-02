package dev.runfilm.ingest.claudecode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.runfilm.ingest.session.SessionLogFormat;
import dev.runfilm.ingest.session.SessionLogParser;
import dev.runfilm.ingest.session.SessionParseException;
import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.session.PromptText;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude Code 세션 로그(JSONL)를 한 줄씩 읽어 {@link TimelineEvent} 목록으로 바꾼다.
 * 포맷 정리는 docs/log-formats.md 참고.
 *
 * <p>파일 전체를 메모리에 올리지 않고 줄 단위로 처리한다. 앱 내부 기록 줄(대부분이 여기에 해당하고 크기도 크다)은
 * JSON 파싱 없이 건너뛴다. 깨진 줄은 예외 없이 세고 넘어간다.
 */
@Component
public class ClaudeCodeSessionParser implements SessionLogParser {

    private static final int MAX_WARNINGS = 20;

    private static final Set<String> FILE_WRITE_TOOLS = Set.of("Write");
    private static final Set<String> FILE_EDIT_TOOLS = Set.of("Edit", "MultiEdit", "NotebookEdit");
    private static final Set<String> COMMAND_TOOLS = Set.of("Bash", "PowerShell");

    /** user/assistant 줄일 가능성이 있는지 빠르게 거른다 */
    private static final Pattern MESSAGE_LINE = Pattern.compile("\"type\"\\s*:\\s*\"(?:user|assistant)\"");
    /** 사람이 쓴 것이 아니라 앱이 끼워 넣은 프롬프트 */
    private static final Pattern SYSTEM_PROMPT_TAG = Pattern.compile(
            "^<(?:task-notification|local-command-stdout|local-command-stderr|local-command-caveat|system-reminder|scheduled-task)\\b");
    private static final Pattern COMMAND_NAME = Pattern.compile("<command-name>\\s*(.*?)\\s*</command-name>", Pattern.DOTALL);
    private static final Pattern COMMAND_ARGS = Pattern.compile("<command-args>(.*?)</command-args>", Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("</?[A-Za-z][\\w-]*(?:\\s[^<>\\n]*)?>");
    private static final Pattern EXIT_CODE = Pattern.compile("^(?:Error: )?Exit code (\\d+)");
    private static final String INTERRUPTED_PREFIX = "[Request interrupted by user";
    private static final String REJECTED_RESULT = "User rejected tool use";
    private static final String REJECTED_CONTENT_PREFIX = "The user doesn't want to proceed";
    /** 거부하면서 사용자가 남긴 말 */
    private static final Pattern REJECTION_REASON = Pattern.compile("the user said:\\s*(.+)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    /** AskUserQuestion 결과: "질문"="답" */
    private static final Pattern ANSWER_PAIR = Pattern.compile("\"([^\"]*)\"\\s*=\\s*\"([^\"]*)\"");
    private static final String ASK_TOOL = "AskUserQuestion";
    private static final String PLAN_TOOL = "ExitPlanMode";

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SessionParserProperties properties;

    public ClaudeCodeSessionParser(SessionParserProperties properties) {
        this.properties = properties;
    }

    @Override
    public SessionLogFormat format() {
        return SessionLogFormat.CLAUDE_CODE;
    }

    public SessionParseResult parse(Path file) {
        String name = file.getFileName().toString();
        String fallbackSessionId = name.endsWith(".jsonl") ? name.substring(0, name.length() - ".jsonl".length()) : name;
        try (InputStream in = Files.newInputStream(file)) {
            return parse(in, fallbackSessionId);
        } catch (IOException e) {
            throw new SessionParseException("세션 로그를 읽을 수 없습니다: " + name, e);
        }
    }

    /**
     * @param fallbackSessionId 줄에 sessionId가 없을 때 쓸 값 (보통 파일 이름)
     */
    @Override
    public SessionParseResult parse(InputStream in, String fallbackSessionId) {
        Context ctx = new Context(fallbackSessionId);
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
                if (!MESSAGE_LINE.matcher(line).find()) {
                    continue;
                }
                JsonNode node;
                try {
                    node = mapper.readTree(line);
                } catch (JacksonException e) {
                    ctx.invalid(lineNumber, "JSON 형식이 아닙니다");
                    continue;
                }
                handleLine(node, lineNumber, ctx);
            }
        } catch (IOException e) {
            throw new SessionParseException("세션 로그를 읽는 중 오류가 났습니다", e);
        }
        return new SessionParseResult(ctx.sessionId(), ctx.events, ctx.totalLines, ctx.invalidLines, ctx.warnings);
    }

    // ---- 줄 단위 처리 ----

    private void handleLine(JsonNode node, int lineNumber, Context ctx) {
        String type = text(node.get("type"));
        if (!"user".equals(type) && !"assistant".equals(type)) {
            return;
        }
        if (bool(node.get("isMeta")) || bool(node.get("isCompactSummary")) || bool(node.get("isApiErrorMessage"))) {
            return;
        }
        String uuid = text(node.get("uuid"));
        if (uuid != null && !ctx.seenLines.add(uuid)) {
            return; // 같은 줄이 다시 기록된 경우
        }
        Instant at = timestamp(node.get("timestamp"));
        if (at == null) {
            ctx.invalid(lineNumber, "timestamp가 없거나 형식이 틀렸습니다");
            return;
        }
        JsonNode message = node.get("message");
        if (message == null || !message.isObject()) {
            ctx.invalid(lineNumber, "message가 없습니다");
            return;
        }

        String sessionId = text(node.get("sessionId"));
        if (sessionId != null && ctx.observedSessionId == null) {
            ctx.observedSessionId = sessionId;
        }
        // cwd는 세션 중에 명령에 따라 하위 디렉터리로 바뀐다 (예: cd backend).
        // 경로를 저장소 기준으로 맞추려면 세션이 시작된 디렉터리(첫 cwd)를 기준으로 삼는다.
        String cwd = text(node.get("cwd"));
        if (cwd != null && ctx.projectRoot == null) {
            ctx.projectRoot = cwd;
        }
        Line line = new Line(
                at,
                sessionId != null ? sessionId : ctx.fallbackSessionId,
                ctx.projectRoot,
                bool(node.get("isSidechain")),
                text(node.get("agentId")));

        JsonNode content = message.get("content");
        if ("user".equals(type)) {
            handleUser(node, content, line, ctx);
        } else {
            handleAssistant(content, line, ctx);
        }
    }

    /** @param projectRoot 세션의 첫 cwd. 파일 경로를 상대 경로로 바꾸는 기준 */
    private record Line(Instant at, String sessionId, String projectRoot, boolean sidechain, String agentId) {
    }

    private void handleUser(JsonNode node, JsonNode content, Line line, Context ctx) {
        if (content == null) {
            return;
        }
        if (content.isString()) {
            handlePrompt(node, content.stringValue(), line, ctx);
            return;
        }
        if (!content.isArray()) {
            return;
        }
        for (JsonNode block : content) {
            String blockType = text(block.get("type"));
            if ("tool_result".equals(blockType)) {
                handleToolResult(block, node.get("toolUseResult"), line, ctx);
            } else if ("text".equals(blockType)) {
                String text = text(block.get("text"));
                if (text == null) {
                    continue;
                }
                if (text.startsWith(INTERRUPTED_PREFIX)) {
                    handleInterruption(line, ctx);
                } else {
                    handlePrompt(node, text, line, ctx);
                }
            }
        }
    }

    private void handlePrompt(JsonNode node, String rawText, Line line, Context ctx) {
        if (line.sidechain()) {
            return; // 서브에이전트 로그의 프롬프트는 부모가 넘긴 작업 지시다
        }
        JsonNode origin = node.get("origin");
        if (origin != null && origin.isObject() && !"human".equals(text(origin.get("kind")))) {
            return;
        }
        String text = rawText.strip();
        if (text.isEmpty() || SYSTEM_PROMPT_TAG.matcher(text).lookingAt()) {
            return;
        }

        Map<String, Object> attributes = new LinkedHashMap<>();
        String summary;
        Matcher command = COMMAND_NAME.matcher(text);
        if (text.startsWith("<command-") && command.find()) {
            String name = command.group(1);
            Matcher argsMatcher = COMMAND_ARGS.matcher(text);
            String args = argsMatcher.find() ? argsMatcher.group(1).strip() : "";
            attributes.put("command", name);
            if (!args.isEmpty()) {
                putText(attributes, "commandArgs", args, properties.maxTextChars());
            }
            summary = (name + " " + firstLine(args)).strip();
            putText(attributes, "text", (name + " " + args).strip(), properties.maxTextChars());
        } else {
            putText(attributes, "text", text, properties.maxTextChars());
            PromptText prompt = PromptText.split(text);
            prompt.putInto(attributes, properties.maxTextChars());
            if (!prompt.hasPasted()) {
                summary = summaryOf(text);
            } else if (!prompt.ownText().isEmpty()) {
                summary = summaryOf(prompt.ownText());
            } else {
                summary = "[붙여 넣은 글] " + summaryOf(prompt.pastedText());
            }
        }
        ctx.add(line, EventType.USER_PROMPT, summary, null, attributes);
    }

    private void handleInterruption(Line line, Context ctx) {
        if (line.sidechain()) {
            return;
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("interrupted", true);
        ctx.add(line, EventType.USER_PROMPT, "[사용자가 작업을 중단함]", null, attributes);
    }

    private void handleAssistant(JsonNode content, Line line, Context ctx) {
        if (content == null) {
            return;
        }
        if (content.isString()) {
            handleAssistantText(content.stringValue(), line, ctx);
            return;
        }
        if (!content.isArray()) {
            return;
        }
        for (JsonNode block : content) {
            String blockType = text(block.get("type"));
            if ("text".equals(blockType)) {
                handleAssistantText(text(block.get("text")), line, ctx);
            } else if ("tool_use".equals(blockType)) {
                handleToolUse(block, line, ctx);
            }
            // thinking 등 나머지 블록은 저장하지 않는다
        }
    }

    private void handleAssistantText(String text, Line line, Context ctx) {
        if (text == null || text.isBlank()) {
            return;
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        putText(attributes, "text", text.strip(), properties.maxTextChars());
        ctx.add(line, EventType.ASSISTANT_MESSAGE, summaryOf(text), null, attributes);
    }

    private void handleToolUse(JsonNode block, Line line, Context ctx) {
        String id = text(block.get("id"));
        String tool = text(block.get("name"));
        if (tool == null) {
            return;
        }
        if (id != null && !ctx.seenToolUses.add(id)) {
            return;
        }
        JsonNode input = block.get("input");
        if (input == null || !input.isObject()) {
            input = mapper.createObjectNode();
        }

        Map<String, Object> attributes = new LinkedHashMap<>();
        if (id != null) {
            attributes.put("toolUseId", id);
        }
        attributes.put("tool", tool);

        EventType type;
        String filePath = null;
        String summary;
        if (FILE_WRITE_TOOLS.contains(tool)) {
            type = EventType.FILE_WRITE;
            filePath = relativize(text(input.get("file_path")), line.projectRoot());
            String content = text(input.get("content"));
            if (content != null) {
                attributes.put("lineCount", (int) content.lines().count());
                putText(attributes, "content", content, properties.maxFileContentChars());
            }
            summary = tool + " " + nullToEmpty(filePath);
        } else if (FILE_EDIT_TOOLS.contains(tool)) {
            type = EventType.FILE_EDIT;
            String rawPath = text(input.get("file_path"));
            filePath = relativize(rawPath != null ? rawPath : text(input.get("notebook_path")), line.projectRoot());
            putText(attributes, "oldString", text(input.get("old_string")), properties.maxFileContentChars());
            putText(attributes, "newString", text(input.get("new_string")), properties.maxFileContentChars());
            if (bool(input.get("replace_all"))) {
                attributes.put("replaceAll", true);
            }
            JsonNode edits = input.get("edits");
            if (edits != null && edits.isArray()) {
                attributes.put("editCount", edits.size());
            }
            summary = tool + " " + nullToEmpty(filePath);
        } else if (COMMAND_TOOLS.contains(tool)) {
            type = EventType.COMMAND_RUN;
            String command = nullToEmpty(text(input.get("command")));
            putText(attributes, "command", command, properties.maxTextChars());
            putText(attributes, "description", text(input.get("description")), properties.maxTextChars());
            summary = firstLine(command);
        } else {
            type = EventType.TOOL_CALL;
            putText(attributes, "input", mapper.writeValueAsString(input), properties.maxTextChars());
            summary = toolCallSummary(tool, input);
        }

        if (id != null) {
            ctx.toolCalls.put(id, new ToolCall(tool, type, filePath));
        }
        ctx.add(line, type, summary.isBlank() ? tool : summary, filePath, attributes);
    }

    private record ToolCall(String tool, EventType type, String filePath) {
    }

    private void handleToolResult(JsonNode block, JsonNode toolUseResult, Line line, Context ctx) {
        String id = text(block.get("tool_use_id"));
        ToolCall call = id == null ? null : ctx.toolCalls.get(id);
        String tool = call == null ? null : call.tool();
        boolean isError = bool(block.get("is_error"));
        String output = resultText(block.get("content"));

        boolean rejected = isError && (REJECTED_RESULT.equals(text(toolUseResult))
                || output.startsWith(REJECTED_CONTENT_PREFIX));
        String rejectionReason = rejected ? rejectionReason(output) : null;
        if (call != null && !line.sidechain() && (ASK_TOOL.equals(tool) || PLAN_TOOL.equals(tool))) {
            handleUserAnswer(id, tool, rejected, isError, rejectionReason, output, line, ctx);
            return;
        }
        Integer exitCode = null;
        if (!rejected && call != null && call.type() == EventType.COMMAND_RUN) {
            Matcher m = EXIT_CODE.matcher(output);
            if (m.find()) {
                exitCode = Integer.parseInt(m.group(1));
            } else if (!isError) {
                exitCode = 0;
            }
        }

        Map<String, Object> attributes = new LinkedHashMap<>();
        if (id != null) {
            attributes.put("toolUseId", id);
        }
        if (tool != null) {
            attributes.put("tool", tool);
        }
        attributes.put("isError", isError);
        if (rejected) {
            attributes.put("rejected", true);
            putText(attributes, "rejectionReason", rejectionReason, properties.maxTextChars());
        }
        if (exitCode != null) {
            attributes.put("exitCode", exitCode);
        }
        if (toolUseResult != null && toolUseResult.isObject()) {
            if (bool(toolUseResult.get("interrupted"))) {
                attributes.put("interrupted", true);
            }
            String writeType = text(toolUseResult.get("type"));
            if (call != null && call.type() == EventType.FILE_WRITE && writeType != null) {
                attributes.put("writeType", writeType);
            }
        }
        putText(attributes, "output", output, properties.maxOutputChars());

        String label = tool == null ? "도구" : tool;
        String summary;
        if (rejected) {
            summary = "거부됨 · " + label + (rejectionReason == null ? "" : " · " + firstLine(rejectionReason));
        } else if (exitCode != null) {
            summary = "exit " + exitCode + " · " + firstLine(stripExitCodeLine(output));
        } else if (isError) {
            summary = "오류 · " + label + " · " + firstLine(output);
        } else if (call != null && call.filePath() != null) {
            String verb = "create".equals(attributes.get("writeType")) ? "생성" : "수정";
            summary = verb + " · " + call.filePath();
        } else {
            summary = label + " · " + firstLine(output);
        }
        ctx.add(line, EventType.TOOL_RESULT, summary, call == null ? null : call.filePath(), attributes);
    }

    /**
     * AI가 사용자에게 물은 질문(AskUserQuestion)의 답, 계획(ExitPlanMode)의 승인·반려.
     * 도구 결과가 아니라 사용자의 결정이므로 {@link EventType#USER_ANSWER}로 낸다.
     */
    private void handleUserAnswer(String id, String tool, boolean rejected, boolean isError, String reason,
                                  String output, Line line, Context ctx) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (id != null) {
            attributes.put("toolUseId", id);
        }
        attributes.put("tool", tool);
        String summary;
        if (PLAN_TOOL.equals(tool)) {
            boolean approved = !rejected && !isError;
            attributes.put("answerKind", "PLAN");
            attributes.put("approved", approved);
            putText(attributes, "reason", reason, properties.maxTextChars());
            summary = approved ? "계획 승인" : "계획 반려" + (reason == null ? "" : " · " + firstLine(reason));
        } else {
            attributes.put("answerKind", "QUESTION");
            if (rejected || isError) {
                attributes.put("declined", true);
                putText(attributes, "reason", reason, properties.maxTextChars());
                summary = "질문에 답하지 않음" + (reason == null ? "" : " · " + firstLine(reason));
            } else {
                List<String> answers = new ArrayList<>();
                List<String> pairs = new ArrayList<>();
                Matcher m = ANSWER_PAIR.matcher(output);
                while (m.find()) {
                    answers.add(m.group(2));
                    pairs.add(m.group(1) + " → " + m.group(2));
                }
                putText(attributes, "answer", pairs.isEmpty() ? output : String.join("\n", pairs), properties.maxTextChars());
                summary = "선택 · " + (answers.isEmpty() ? firstLine(output) : String.join(", ", answers));
            }
        }
        ctx.add(line, EventType.USER_ANSWER, summary, null, attributes);
    }

    private String toolCallSummary(String tool, JsonNode input) {
        if (ASK_TOOL.equals(tool)) {
            JsonNode questions = input.get("questions");
            if (questions != null && questions.isArray() && !questions.isEmpty()) {
                String question = text(questions.get(0).get("question"));
                if (question != null) {
                    return "질문 · " + firstLine(question);
                }
            }
        } else if (PLAN_TOOL.equals(tool)) {
            String plan = text(input.get("plan"));
            if (plan != null) {
                return "계획 제안 · " + summaryOf(plan).replaceFirst("^#+\\s*", "");
            }
        }
        return tool;
    }

    private static String rejectionReason(String output) {
        Matcher m = REJECTION_REASON.matcher(output);
        if (!m.find()) {
            return null;
        }
        String reason = m.group(1).strip();
        return reason.isEmpty() ? null : reason;
    }

    // ---- 도우미 ----

    private static String resultText(JsonNode content) {
        if (content == null) {
            return "";
        }
        if (content.isString()) {
            return content.stringValue();
        }
        if (content.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode block : content) {
                String text = text(block.get("text"));
                if (text != null) {
                    parts.add(text);
                }
            }
            return String.join("\n", parts);
        }
        return "";
    }

    private static String stripExitCodeLine(String output) {
        int newline = output.indexOf('\n');
        return EXIT_CODE.matcher(output).find() && newline >= 0 ? output.substring(newline + 1) : output;
    }

    /** cwd 아래 경로면 저장소 기준 상대 경로로 바꾼다 (git 커밋의 파일 경로와 맞추기 위해) */
    static String relativize(String path, String cwd) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String normalized = path.replace('\\', '/');
        if (cwd != null && !cwd.isBlank()) {
            String base = cwd.replace('\\', '/');
            if (!base.endsWith("/")) {
                base += "/";
            }
            if (normalized.length() > base.length() && normalized.regionMatches(true, 0, base, 0, base.length())) {
                return normalized.substring(base.length());
            }
        }
        return normalized;
    }

    /** 태그를 걷어 낸 첫 번째 내용 있는 줄 */
    static String summaryOf(String text) {
        String withoutTags = TAG.matcher(text).replaceAll("");
        for (String candidate : withoutTags.split("\\R")) {
            if (!candidate.isBlank()) {
                return candidate.strip();
            }
        }
        return firstLine(text);
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        for (String candidate : text.split("\\R")) {
            if (!candidate.isBlank()) {
                return candidate.strip();
            }
        }
        return "";
    }

    private static void putText(Map<String, Object> attributes, String key, String value, int max) {
        if (value == null) {
            return;
        }
        if (value.length() > max) {
            attributes.put(key, value.substring(0, max));
            attributes.put(key + "Truncated", true);
        } else {
            attributes.put(key, value);
        }
    }

    private static String text(JsonNode node) {
        return node != null && node.isString() ? node.stringValue() : null;
    }

    private static boolean bool(JsonNode node) {
        return node != null && node.isBoolean() && node.asBoolean();
    }

    private static Instant timestamp(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static final class Context {
        final String fallbackSessionId;
        final List<TimelineEvent> events = new ArrayList<>();
        final Set<String> seenLines = new HashSet<>();
        final Set<String> seenToolUses = new HashSet<>();
        final Map<String, ToolCall> toolCalls = new HashMap<>();
        final List<String> warnings = new ArrayList<>();
        String observedSessionId;
        String projectRoot;
        int totalLines;
        int invalidLines;

        Context(String fallbackSessionId) {
            this.fallbackSessionId = fallbackSessionId;
        }

        String sessionId() {
            return observedSessionId != null ? observedSessionId : fallbackSessionId;
        }

        void invalid(int lineNumber, String reason) {
            invalidLines++;
            if (warnings.size() < MAX_WARNINGS) {
                warnings.add(lineNumber + "번째 줄: " + reason);
            }
        }

        void add(Line line, EventType type, String summary, String filePath, Map<String, Object> attributes) {
            if (line.sidechain()) {
                attributes.put("sidechain", true);
                if (line.agentId() != null) {
                    attributes.put("agentId", line.agentId());
                }
            }
            events.add(TimelineEvent.session(line.at(), line.sessionId(), type, summary, filePath, attributes));
        }
    }
}
