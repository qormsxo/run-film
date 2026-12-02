package dev.runfilm.judgment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/** 판단 분석 테스트용 타임라인 빌더. 이벤트마다 1초씩 뒤로 간다. */
final class Timeline {

    private final List<TimelineEvent> events = new ArrayList<>();
    private Instant clock = Instant.parse("2026-11-30T10:00:00Z");
    private String session = "s1";

    Timeline session(String id) {
        session = id;
        return this;
    }

    Timeline prompt(String text) {
        return add(EventType.USER_PROMPT, text, attrs("text", text));
    }

    Timeline promptWithPaste(String own, String pasted) {
        return add(EventType.USER_PROMPT, own, attrs("text", own + "\n" + pasted, "ownText", own, "pastedText", pasted));
    }

    Timeline interrupt() {
        return add(EventType.USER_PROMPT, "[사용자가 작업을 중단함]", attrs("interrupted", true));
    }

    Timeline assistant(String text) {
        return add(EventType.ASSISTANT_MESSAGE, text, attrs("text", text));
    }

    Timeline command(String id, String command) {
        return add(EventType.COMMAND_RUN, command, attrs("toolUseId", id, "command", command));
    }

    Timeline result(String id, int exitCode, String output) {
        return add(EventType.TOOL_RESULT, "exit " + exitCode, attrs("toolUseId", id, "exitCode", exitCode,
                "isError", exitCode != 0, "output", output));
    }

    Timeline rejected(String id) {
        return add(EventType.TOOL_RESULT, "거부됨", attrs("toolUseId", id, "isError", true, "rejected", true));
    }

    Timeline edit(String id, String path) {
        Map<String, Object> a = attrs("toolUseId", id, "oldString", "a", "newString", "b");
        clock = clock.plusSeconds(1);
        events.add(TimelineEvent.session(clock, session, EventType.FILE_EDIT, "Edit " + path, path, a));
        return this;
    }

    Timeline question(String question) {
        return add(EventType.TOOL_CALL, "질문 · " + question, attrs("tool", "AskUserQuestion"));
    }

    Timeline answer(String answer) {
        return add(EventType.USER_ANSWER, "선택 · " + answer, attrs("answerKind", "QUESTION", "answer", "Q → " + answer));
    }

    Timeline planAnswer(boolean approved, String reason) {
        Map<String, Object> a = attrs("answerKind", "PLAN", "approved", approved);
        if (reason != null) {
            a.put("reason", reason);
        }
        return add(EventType.USER_ANSWER, approved ? "계획 승인" : "계획 반려", a);
    }

    Timeline commit(GitCommit commit) {
        events.add(TimelineEvent.commit(commit));
        return this;
    }

    Instant now() {
        return clock;
    }

    List<TimelineEvent> build() {
        return List.copyOf(events);
    }

    private Timeline add(EventType type, String summary, Map<String, Object> attributes) {
        clock = clock.plusSeconds(1);
        events.add(TimelineEvent.session(clock, session, type, summary, null, attributes));
        return this;
    }

    private static Map<String, Object> attrs(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }
}
