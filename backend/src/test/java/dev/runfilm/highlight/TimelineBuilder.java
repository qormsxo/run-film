package dev.runfilm.highlight;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.ChangeType;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.git.route.RouteFramework;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/** 하이라이트 테스트용 타임라인을 순서대로 쌓는다. 이벤트마다 시각이 10초씩 늘어난다. */
public final class TimelineBuilder {

    public static final Instant START = Instant.parse("2026-11-30T10:00:00Z");

    private final List<TimelineEvent> events = new ArrayList<>();
    private Instant now = START;
    private int toolUses;
    private int commits;

    public static TimelineBuilder timeline() {
        return new TimelineBuilder();
    }

    public List<TimelineEvent> build() {
        return List.copyOf(events);
    }

    public int lastIndex() {
        return events.size() - 1;
    }

    public TimelineBuilder wait(Duration duration) {
        now = now.plus(duration);
        return this;
    }

    public TimelineBuilder prompt(String text) {
        return session(EventType.USER_PROMPT, text, null, Map.of("text", text));
    }

    /** 명령 실행 + 결과 두 이벤트 */
    public TimelineBuilder command(String command, int exitCode, String output) {
        String id = nextToolUse();
        session(EventType.COMMAND_RUN, command, null, Map.of("toolUseId", id, "tool", "Bash", "command", command));
        String result = exitCode == 0 ? output : "Exit code " + exitCode + "\n" + output;
        return session(EventType.TOOL_RESULT, "exit " + exitCode, null, Map.of(
                "toolUseId", id, "tool", "Bash", "isError", exitCode != 0, "exitCode", exitCode, "output", result));
    }

    public TimelineBuilder rejectedCommand(String command) {
        String id = nextToolUse();
        session(EventType.COMMAND_RUN, command, null, Map.of("toolUseId", id, "tool", "Bash", "command", command));
        return session(EventType.TOOL_RESULT, "거부됨", null, Map.of(
                "toolUseId", id, "tool", "Bash", "isError", true, "rejected", true, "output", "rejected"));
    }

    public TimelineBuilder write(String path, String content) {
        return fileTool(EventType.FILE_WRITE, path, Map.of("content", content, "lineCount", (int) content.lines().count()), false);
    }

    public TimelineBuilder rejectedWrite(String path, String content) {
        return fileTool(EventType.FILE_WRITE, path, Map.of("content", content, "lineCount", (int) content.lines().count()), true);
    }

    public TimelineBuilder edit(String path, String oldString, String newString) {
        return fileTool(EventType.FILE_EDIT, path, Map.of("oldString", oldString, "newString", newString), false);
    }

    public TimelineBuilder commit(String subject, List<GitFileChange> files, List<ApiRoute> newRoutes) {
        commits++;
        String sha = String.format("%07x", commits) + "0".repeat(33); // shortSha가 0000001, 0000002 ...
        GitCommit commit = new GitCommit(sha, List.of(), "Tester", now, now, ZoneOffset.UTC, subject,
                files, newRoutes, List.of());
        events.add(TimelineEvent.commit(commit));
        now = now.plusSeconds(10);
        return this;
    }

    public TimelineBuilder commit(String subject, List<GitFileChange> files) {
        return commit(subject, files, List.of());
    }

    public static GitFileChange added(String path, int lines) {
        return new GitFileChange(ChangeType.ADDED, path, null, lines, 0, false, null, false);
    }

    public static GitFileChange modified(String path, int insertions, int deletions) {
        return new GitFileChange(ChangeType.MODIFIED, path, null, insertions, deletions, false, null, false);
    }

    public static GitFileChange modified(String path, int insertions, int deletions, String patch) {
        return new GitFileChange(ChangeType.MODIFIED, path, null, insertions, deletions, false, patch, false);
    }

    public static GitFileChange renamed(String from, String to, int insertions, int deletions) {
        return new GitFileChange(ChangeType.RENAMED, to, from, insertions, deletions, false, null, false);
    }

    public static GitFileChange deleted(String path, int lines) {
        return new GitFileChange(ChangeType.DELETED, path, null, 0, lines, false, null, false);
    }

    public static ApiRoute route(String method, String path, String file) {
        return new ApiRoute(method, path, RouteFramework.SPRING, file);
    }

    private TimelineBuilder fileTool(EventType type, String path, Map<String, Object> extra, boolean rejected) {
        String id = nextToolUse();
        Map<String, Object> attrs = new LinkedHashMap<>(extra);
        attrs.put("toolUseId", id);
        attrs.put("tool", type == EventType.FILE_WRITE ? "Write" : "Edit");
        session(type, attrs.get("tool") + " " + path, path, attrs);
        if (rejected) {
            return session(EventType.TOOL_RESULT, "거부됨", path, Map.of(
                    "toolUseId", id, "isError", true, "rejected", true, "output", "rejected"));
        }
        return session(EventType.TOOL_RESULT, "수정 · " + path, path, Map.of(
                "toolUseId", id, "isError", false, "output", "ok"));
    }

    private TimelineBuilder session(EventType type, String summary, String filePath, Map<String, Object> attrs) {
        events.add(TimelineEvent.session(now, "s1", type, summary, filePath, attrs));
        now = now.plusSeconds(10);
        return this;
    }

    private String nextToolUse() {
        return "toolu_" + (++toolUses);
    }
}
