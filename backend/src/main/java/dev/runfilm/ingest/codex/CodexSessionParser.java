package dev.runfilm.ingest.codex;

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
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * Codex CLI 세션 로그({@code ~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl})를 읽는다.
 *
 * <p><b>실제 로그로 검증하지 못했다.</b> 공개된 rollout 형식(줄마다 {@code timestamp}, {@code type}, {@code payload})을
 * 기준으로 만들었다. 포맷 정리는 docs/log-formats.md 참고.
 *
 * <ul>
 *   <li>사용자 메시지: {@code event_msg / user_message}. 이것이 없는 옛 로그는 {@code response_item / message(role=user)}
 *       중 앱이 끼워 넣은 블록({@code <environment_context>} 등)이 아닌 것을 쓴다.</li>
 *   <li>AI 응답: {@code response_item / message(role=assistant)}. 같은 내용의 {@code event_msg / agent_message}는 건너뛴다.</li>
 *   <li>명령: {@code function_call}(shell, shell_command, exec_command)과 {@code local_shell_call}.
 *       결과({@code function_call_output})에서 종료 코드를 읽는다.</li>
 *   <li>파일 변경: {@code apply_patch} 패치 본문을 파일별 FILE_WRITE / FILE_EDIT로 나눈다.</li>
 *   <li>중단: {@code event_msg / turn_aborted}.</li>
 *   <li>명령 실행 승인 같은 사용자 결정은 rollout에 남지 않아 읽지 않는다.</li>
 * </ul>
 */
@Component
public class CodexSessionParser implements SessionLogParser {

    private static final int MAX_WARNINGS = 20;

    private static final Set<String> SHELL_TOOLS = Set.of("shell", "shell_command", "exec_command", "container.exec");
    private static final Pattern EXIT_CODE = Pattern.compile("(?:\"exit_code\"\\s*:\\s*|Exit code:?\\s*|Process exited with code\\s*)(-?\\d+)");
    private static final Pattern PATCH_FILE = Pattern.compile("^\\*\\*\\* (Add|Update|Delete) File: (.+)$");

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SessionParserProperties properties;

    public CodexSessionParser(SessionParserProperties properties) {
        this.properties = properties;
    }

    @Override
    public SessionLogFormat format() {
        return SessionLogFormat.CODEX;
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
                handleLine(node, lineNumber, ctx);
            }
        } catch (IOException e) {
            throw new SessionParseException("Codex 세션 로그를 읽는 중 오류가 났습니다", e);
        }
        String sessionId = ctx.sessionId != null ? ctx.sessionId : fallbackSessionId;
        return new SessionParseResult(sessionId, ctx.finish(sessionId), ctx.totalLines, ctx.invalidLines, ctx.warnings);
    }

    private void handleLine(JsonNode node, int lineNumber, Context ctx) {
        String type = text(node.get("type"));
        JsonNode payload = node.get("payload");
        if (type == null || payload == null || !payload.isObject()) {
            return;
        }
        Instant at = timestamp(node.get("timestamp"));
        if (at == null) {
            ctx.invalid(lineNumber, "timestamp가 없거나 형식이 틀렸습니다");
            return;
        }
        switch (type) {
            case "session_meta" -> {
                if (ctx.sessionId == null) {
                    ctx.sessionId = text(payload.get("id"));
                }
                if (ctx.cwd == null) {
                    ctx.cwd = text(payload.get("cwd"));
                }
            }
            case "turn_context" -> {
                if (ctx.cwd == null) {
                    ctx.cwd = text(payload.get("cwd"));
                }
            }
            case "event_msg" -> handleEvent(payload, at, ctx);
            case "response_item" -> handleItem(payload, at, ctx);
            default -> {
                // compacted 등은 쓰지 않는다
            }
        }
    }

    private void handleEvent(JsonNode payload, Instant at, Context ctx) {
        String kind = text(payload.get("type"));
        if ("user_message".equals(kind)) {
            String message = text(payload.get("message"));
            if (message != null && !message.isBlank()) {
                ctx.sawUserMessageEvent = true;
                addPrompt(message, at, false, ctx);
            }
        } else if ("turn_aborted".equals(kind)) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("interrupted", true);
            putText(attributes, "reason", text(payload.get("reason")), properties.maxTextChars());
            ctx.add(at, EventType.USER_PROMPT, "[사용자가 작업을 중단함]", null, attributes, false);
        }
    }

    private void addPrompt(String raw, Instant at, boolean fromResponseItem, Context ctx) {
        String text = raw.strip();
        Map<String, Object> attributes = new LinkedHashMap<>();
        putText(attributes, "text", text, properties.maxTextChars());
        PromptText prompt = PromptText.split(text);
        prompt.putInto(attributes, properties.maxTextChars());
        String summary = prompt.hasPasted() && prompt.ownText().isEmpty()
                ? "[붙여 넣은 글] " + summaryOf(prompt.pastedText())
                : summaryOf(prompt.hasPasted() ? prompt.ownText() : text);
        ctx.add(at, EventType.USER_PROMPT, summary, null, attributes, fromResponseItem);
    }

    private void handleItem(JsonNode payload, Instant at, Context ctx) {
        String kind = nullToEmpty(text(payload.get("type")));
        switch (kind) {
            case "message" -> {
                String role = text(payload.get("role"));
                String text = contentText(payload.get("content"));
                if (text.isBlank()) {
                    return;
                }
                if ("assistant".equals(role)) {
                    Map<String, Object> attributes = new LinkedHashMap<>();
                    putText(attributes, "text", text.strip(), properties.maxTextChars());
                    ctx.add(at, EventType.ASSISTANT_MESSAGE, summaryOf(text), null, attributes, false);
                } else if ("user".equals(role) && !text.strip().startsWith("<")) {
                    addPrompt(text, at, true, ctx); // 옛 로그 대비. user_message 이벤트가 있으면 finish에서 버린다
                }
            }
            case "function_call" -> {
                String name = nullToEmpty(text(payload.get("name")));
                JsonNode args = parseArguments(text(payload.get("arguments")));
                String callId = text(payload.get("call_id"));
                if (SHELL_TOOLS.contains(name)) {
                    addCommand(callId, name, command(args), text(args.get("workdir")), at, ctx);
                } else if ("apply_patch".equals(name)) {
                    addPatch(callId, nullToEmpty(text(args.get("input"))), at, ctx);
                } else {
                    addToolCall(callId, name, args.toString(), at, ctx);
                }
            }
            case "local_shell_call" -> {
                JsonNode action = payload.get("action");
                JsonNode commandNode = action == null ? null : action.get("command");
                String workdir = action == null ? null : text(action.get("working_directory"));
                addCommand(text(payload.get("call_id")), "local_shell", joinCommand(commandNode), workdir, at, ctx);
            }
            case "custom_tool_call" -> {
                String name = nullToEmpty(text(payload.get("name")));
                String input = nullToEmpty(text(payload.get("input")));
                if ("apply_patch".equals(name)) {
                    addPatch(text(payload.get("call_id")), input, at, ctx);
                } else {
                    addToolCall(text(payload.get("call_id")), name, input, at, ctx);
                }
            }
            case "function_call_output", "custom_tool_call_output" -> handleOutput(payload, at, ctx);
            default -> {
                // reasoning, web_search_call 등은 저장하지 않는다
            }
        }
    }

    private void addCommand(String callId, String tool, String command, String workdir, Instant at, Context ctx) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (callId != null) {
            attributes.put("toolUseId", callId);
            ctx.calls.put(callId, new Call(tool, EventType.COMMAND_RUN, null));
        }
        attributes.put("tool", tool);
        putText(attributes, "command", command, properties.maxTextChars());
        if (workdir != null) {
            attributes.put("workdir", workdir);
        }
        ctx.add(at, EventType.COMMAND_RUN, firstLine(command).isEmpty() ? tool : firstLine(command), null, attributes, false);
    }

    private void addToolCall(String callId, String tool, String input, Instant at, Context ctx) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (callId != null) {
            attributes.put("toolUseId", callId);
            ctx.calls.put(callId, new Call(tool, EventType.TOOL_CALL, null));
        }
        attributes.put("tool", tool);
        putText(attributes, "input", input, properties.maxTextChars());
        ctx.add(at, EventType.TOOL_CALL, tool, null, attributes, false);
    }

    /** apply_patch 본문을 파일마다 이벤트 하나로 나눈다 */
    private void addPatch(String callId, String patch, Instant at, Context ctx) {
        List<PatchFile> files = parsePatch(patch);
        if (callId != null) {
            ctx.calls.put(callId, new Call("apply_patch", EventType.FILE_EDIT, files.isEmpty() ? null : files.getFirst().path()));
        }
        for (PatchFile file : files) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            if (callId != null) {
                attributes.put("toolUseId", callId);
            }
            attributes.put("tool", "apply_patch");
            EventType type;
            switch (file.action()) {
                case "Add" -> {
                    type = EventType.FILE_WRITE;
                    attributes.put("lineCount", file.added().size());
                    putText(attributes, "content", String.join("\n", file.added()), properties.maxFileContentChars());
                }
                case "Delete" -> {
                    type = EventType.TOOL_CALL;
                    attributes.put("deleted", true);
                }
                default -> {
                    type = EventType.FILE_EDIT;
                    putText(attributes, "oldString", String.join("\n", file.removed()), properties.maxFileContentChars());
                    putText(attributes, "newString", String.join("\n", file.added()), properties.maxFileContentChars());
                }
            }
            ctx.add(at, type, file.action() + " " + file.path(), file.path(), attributes, false);
        }
    }

    record PatchFile(String action, String path, List<String> removed, List<String> added) {
    }

    /** "*** Add|Update|Delete File: path" 블록마다 지운 줄(-)과 넣은 줄(+)을 모은다. 문맥 줄은 양쪽에 넣는다. */
    static List<PatchFile> parsePatch(String patch) {
        List<PatchFile> files = new ArrayList<>();
        String action = null;
        String path = null;
        List<String> removed = new ArrayList<>();
        List<String> added = new ArrayList<>();
        for (String line : patch.split("\\R")) {
            Matcher m = PATCH_FILE.matcher(line);
            if (m.matches()) {
                if (path != null) {
                    files.add(new PatchFile(action, path, removed, added));
                }
                action = m.group(1);
                path = m.group(2).strip();
                removed = new ArrayList<>();
                added = new ArrayList<>();
            } else if (path == null || line.startsWith("***") || line.startsWith("@@")) {
                continue;
            } else if (line.startsWith("+")) {
                added.add(line.substring(1));
            } else if (line.startsWith("-")) {
                removed.add(line.substring(1));
            } else if (!"Add".equals(action)) {
                String context = line.startsWith(" ") ? line.substring(1) : line;
                removed.add(context);
                added.add(context);
            }
        }
        if (path != null) {
            files.add(new PatchFile(action, path, removed, added));
        }
        return files;
    }

    private void handleOutput(JsonNode payload, Instant at, Context ctx) {
        String callId = text(payload.get("call_id"));
        Call call = callId == null ? null : ctx.calls.get(callId);
        String output = outputText(payload.get("output"));
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (callId != null) {
            attributes.put("toolUseId", callId);
        }
        String tool = call == null ? "도구" : call.tool();
        attributes.put("tool", tool);
        Integer exitCode = null;
        if (call != null && call.type() == EventType.COMMAND_RUN) {
            Matcher m = EXIT_CODE.matcher(output);
            if (m.find()) {
                exitCode = Integer.parseInt(m.group(1));
                attributes.put("exitCode", exitCode);
            }
        }
        boolean isError = exitCode != null && exitCode != 0;
        attributes.put("isError", isError);
        putText(attributes, "output", output, properties.maxOutputChars());
        String summary = exitCode != null
                ? "exit " + exitCode + " · " + firstLine(output.replaceFirst("(?s)^.*?Output:\\s*", ""))
                : tool + " · " + firstLine(output);
        ctx.add(at, EventType.TOOL_RESULT, summary, call == null ? null : call.filePath(), attributes, false);
    }

    private JsonNode parseArguments(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return mapper.createObjectNode();
        }
        try {
            JsonNode node = mapper.readTree(arguments);
            return node.isObject() ? node : mapper.createObjectNode();
        } catch (JacksonException e) {
            return mapper.createObjectNode().put("raw", arguments);
        }
    }

    /** shell 인자: command(배열 또는 문자열), cmd(문자열) */
    private static String command(JsonNode args) {
        JsonNode command = args.get("command");
        if (command == null) {
            command = args.get("cmd");
        }
        return joinCommand(command);
    }

    /** ["bash","-lc","..."] 이면 마지막 인자, 그 밖에는 공백으로 잇는다 */
    private static String joinCommand(JsonNode command) {
        if (command == null) {
            return "";
        }
        if (command.isString()) {
            return command.stringValue();
        }
        List<String> parts = new ArrayList<>();
        if (command.isArray()) {
            for (JsonNode part : command) {
                parts.add(nullToEmpty(text(part)));
            }
        }
        if (parts.size() >= 3 && (parts.get(parts.size() - 2).equals("-lc") || parts.get(parts.size() - 2).equals("-c"))) {
            return parts.getLast();
        }
        return String.join(" ", parts);
    }

    private static String contentText(JsonNode content) {
        if (content == null) {
            return "";
        }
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

    /** output은 문자열, {"output": ..., "metadata": {...}} 를 담은 문자열, 또는 객체일 수 있다 */
    private String outputText(JsonNode output) {
        if (output == null) {
            return "";
        }
        if (output.isObject()) {
            String content = text(output.get("content"));
            return content != null ? content : output.toString();
        }
        String text = nullToEmpty(text(output));
        if (text.startsWith("{")) {
            try {
                JsonNode parsed = mapper.readTree(text);
                String inner = text(parsed.get("output"));
                JsonNode metadata = parsed.get("metadata");
                if (inner != null) {
                    return metadata != null ? inner + "\n" + metadata : inner;
                }
            } catch (JacksonException e) {
                // 문자열 그대로 쓴다
            }
        }
        return text;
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

    private record Call(String tool, EventType type, String filePath) {
    }

    private record Pending(Instant at, EventType type, String summary, String rawPath, Map<String, Object> attributes,
                           boolean fromResponseItem) {
    }

    private static final class Context {
        final List<Pending> pending = new ArrayList<>();
        final Map<String, Call> calls = new HashMap<>();
        final List<String> warnings = new ArrayList<>();
        String sessionId;
        String cwd;
        boolean sawUserMessageEvent;
        int totalLines;
        int invalidLines;

        void invalid(int lineNumber, String reason) {
            invalidLines++;
            if (warnings.size() < MAX_WARNINGS) {
                warnings.add(lineNumber + "번째 줄: " + reason);
            }
        }

        void add(Instant at, EventType type, String summary, String rawPath, Map<String, Object> attributes,
                 boolean fromResponseItem) {
            pending.add(new Pending(at, type, summary, rawPath, attributes, fromResponseItem));
        }

        List<TimelineEvent> finish(String sessionId) {
            List<TimelineEvent> events = new ArrayList<>(pending.size());
            for (Pending p : pending) {
                if (p.fromResponseItem() && sawUserMessageEvent) {
                    continue;
                }
                String path = relativize(p.rawPath(), cwd);
                String summary = p.rawPath() == null ? p.summary() : p.summary().replace(p.rawPath(), path);
                events.add(TimelineEvent.session(p.at(), sessionId, p.type(), summary, path, p.attributes()));
            }
            return events;
        }
    }
}
