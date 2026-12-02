package dev.runfilm.judgment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.detector.DetectionContext;
import dev.runfilm.highlight.detector.Diffs;
import dev.runfilm.highlight.detector.TestRuns.TestRun;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * 턴 뒤에 결과가 어떻게 바뀌었나: 사용자의 요구에 대한 근거.
 *
 * @param diff        이 턴에서 AI가 실제로 반영한 파일 변경 (세션 로그 기준 추정치)
 * @param commands    실행한 명령 수
 * @param testBefore  이 턴 전에 마지막으로 돌린 테스트. 없으면 null.
 * @param testAfter   이 턴 안에서 마지막으로 돌린 테스트. 없으면 null.
 * @param commits     이 턴 동안 생긴 커밋 ("abc1234 제목")
 * @param newRoutes   그 커밋들에서 새로 생긴 API
 * @param aiReply     이 턴에서 AI가 처음 한 말 (한 줄)
 */
public record TurnOutcome(
        DiffSummary diff,
        int commands,
        TestRun testBefore,
        TestRun testAfter,
        List<String> commits,
        List<String> newRoutes,
        String aiReply) {

    public TurnOutcome {
        commits = List.copyOf(commits);
        newRoutes = List.copyOf(newRoutes);
    }

    public static TurnOutcome of(UserTurn turn, DetectionContext context, List<TestRun> testRuns) {
        List<TimelineEvent> timeline = context.timeline();
        List<TimelineEvent> fileEvents = new ArrayList<>();
        int commands = 0;
        List<String> commits = new ArrayList<>();
        Set<String> routes = new LinkedHashSet<>();
        String aiReply = null;
        Set<Integer> window = new LinkedHashSet<>(turn.resultIndexes());
        for (int index : turn.resultIndexes()) {
            TimelineEvent event = timeline.get(index);
            if (context.isAppliedFileChange(index)) {
                fileEvents.add(event);
            } else if (event.type() == EventType.COMMAND_RUN) {
                commands++;
            } else if (event.type() == EventType.ASSISTANT_MESSAGE && aiReply == null) {
                aiReply = event.summary();
            } else if (event.detail() instanceof EventDetail.Commit c) {
                GitCommit commit = c.commit();
                commits.add(commit.shortSha() + " " + commit.subject());
                commit.newRoutes().stream().map(ApiRoute::key).forEach(routes::add);
            }
        }
        TestRun before = null;
        TestRun after = null;
        for (TestRun run : testRuns) {
            if (run.resultIndex() < turn.promptIndex()) {
                before = run;
            } else if (window.contains(run.resultIndex())) {
                after = run;
            }
        }
        return new TurnOutcome(Diffs.fromSessionEvents(fileEvents, null), commands, before, after, commits,
                List.copyOf(routes), aiReply);
    }

    /** 실패하던 테스트가 이 턴에서 통과로 바뀌었나 */
    public boolean fixedTests() {
        return testAfter != null && testAfter.passed() && testBefore != null && !testBefore.passed();
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("files", diff.topFiles().stream().map(DiffSummary.FileStat::path).toList());
        json.put("fileCount", diff.filesChanged());
        json.put("linesAdded", diff.insertions());
        json.put("linesDeleted", diff.deletions());
        json.put("commands", commands);
        json.put("commits", commits);
        json.put("newRoutes", newRoutes);
        json.put("testBefore", testBefore == null ? null : testBefore.badge());
        json.put("testAfter", testAfter == null ? null : testAfter.badge());
        json.put("aiReply", aiReply);
        return json;
    }
}
