package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * 탐지기들이 공유하는 입력과, 여러 탐지기가 함께 쓰는 계산 결과(명령-결과 짝, 실패한 도구 호출).
 * 타임라인 인덱스가 곧 event.seq 이다.
 */
public final class DetectionContext {

    private final List<TimelineEvent> timeline;
    private final HighlightProperties properties;
    private final RouteExtractor routeExtractor;
    private final List<CommandRun> commandRuns;
    private final Set<String> failedToolUses;

    public DetectionContext(List<TimelineEvent> timeline, HighlightProperties properties, RouteExtractor routeExtractor) {
        this.timeline = List.copyOf(timeline);
        this.properties = properties;
        this.routeExtractor = routeExtractor;
        this.failedToolUses = new HashSet<>();
        this.commandRuns = pairCommands();
    }

    public List<TimelineEvent> timeline() {
        return timeline;
    }

    public TimelineEvent event(int index) {
        return timeline.get(index);
    }

    public HighlightProperties properties() {
        return properties;
    }

    public RouteExtractor routeExtractor() {
        return routeExtractor;
    }

    /** 결과 시각 순서의 명령 실행 목록 */
    public List<CommandRun> commandRuns() {
        return commandRuns;
    }

    /** 세션 이벤트의 속성. 커밋 이벤트면 빈 맵. */
    public static Map<String, Object> attributes(TimelineEvent event) {
        return event.detail() instanceof EventDetail.Session session ? session.attributes() : Map.of();
    }

    /** 실제로 반영된(거부·오류가 아닌) 파일 쓰기·수정 이벤트 인덱스. {@code from} 초과 {@code to} 미만. */
    public List<Integer> fileChangesBetween(int from, int to) {
        List<Integer> indexes = new ArrayList<>();
        for (int i = Math.max(0, from + 1); i < Math.min(to, timeline.size()); i++) {
            if (isAppliedFileChange(i)) {
                indexes.add(i);
            }
        }
        return indexes;
    }

    public boolean isAppliedFileChange(int index) {
        TimelineEvent event = timeline.get(index);
        if (event.type() != EventType.FILE_WRITE && event.type() != EventType.FILE_EDIT) {
            return false;
        }
        Object toolUseId = attributes(event).get("toolUseId");
        return toolUseId == null || !failedToolUses.contains(toolUseId.toString());
    }

    private List<CommandRun> pairCommands() {
        Map<String, Integer> commandCalls = new HashMap<>();
        List<CommandRun> runs = new ArrayList<>();
        for (int i = 0; i < timeline.size(); i++) {
            TimelineEvent event = timeline.get(i);
            Map<String, Object> attrs = attributes(event);
            Object toolUseId = attrs.get("toolUseId");
            if (toolUseId == null) {
                continue;
            }
            String id = toolUseId.toString();
            if (event.type() == EventType.COMMAND_RUN) {
                commandCalls.put(id, i);
            } else if (event.type() == EventType.TOOL_RESULT) {
                if (Boolean.TRUE.equals(attrs.get("isError")) || Boolean.TRUE.equals(attrs.get("rejected"))) {
                    failedToolUses.add(id);
                }
                Integer callIndex = commandCalls.remove(id);
                if (callIndex != null) {
                    Map<String, Object> callAttrs = attributes(timeline.get(callIndex));
                    runs.add(new CommandRun(
                            callIndex,
                            i,
                            event.occurredAt(),
                            String.valueOf(callAttrs.getOrDefault("command", "")),
                            attrs.get("exitCode") instanceof Integer code ? code : null,
                            Boolean.TRUE.equals(attrs.get("rejected")),
                            Boolean.TRUE.equals(attrs.get("interrupted")),
                            String.valueOf(attrs.getOrDefault("output", ""))));
                }
            }
        }
        return List.copyOf(runs);
    }
}
