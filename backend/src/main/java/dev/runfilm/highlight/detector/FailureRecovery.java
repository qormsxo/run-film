package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * "실패 → 코드 수정 → 같은 명령 성공" 구간. 테스트 통과와 에러 해결 탐지기가 함께 쓴다.
 *
 * @param firstFailure 연속 실패 중 첫 번째
 * @param lastFailure  연속 실패 중 마지막 (원인 메시지는 여기서 뽑는다)
 * @param success      처음 성공한 실행
 * @param failures     성공 전까지 실패한 횟수
 * @param fileChanges  첫 실패와 성공 사이의 파일 쓰기·수정 이벤트 인덱스
 */
record FailureRecovery(CommandRun firstFailure, CommandRun lastFailure, CommandRun success, int failures,
                       List<Integer> fileChanges) {

    /** 근거 이벤트: 첫 실패, 마지막 실패, 그 사이 파일 변경, 성공 */
    List<Integer> evidence() {
        Set<Integer> indexes = new LinkedHashSet<>();
        indexes.add(firstFailure.callIndex());
        indexes.add(firstFailure.resultIndex());
        indexes.add(lastFailure.callIndex());
        indexes.add(lastFailure.resultIndex());
        indexes.addAll(fileChanges);
        indexes.add(success.callIndex());
        indexes.add(success.resultIndex());
        return new ArrayList<>(indexes);
    }

    List<String> editedFiles(DetectionContext context) {
        Set<String> files = new LinkedHashSet<>();
        for (int index : fileChanges) {
            String path = context.event(index).filePath();
            if (path != null) {
                files.add(path);
            }
        }
        return new ArrayList<>(files);
    }

    DiffSummary diff(DetectionContext context) {
        List<TimelineEvent> events = fileChanges.stream().map(context::event).toList();
        return Diffs.fromSessionEvents(events, null);
    }

    String elapsed() {
        return Texts.elapsed(firstFailure.finishedAt(), success.finishedAt());
    }

    /** 예: {@code 'cannot find symbol' · 실패 2번 → 파일 3개 수정 → 4분 만에 통과} */
    String description(DetectionContext context, String doneWord) {
        String reason = Texts.failureReason(lastFailure.output());
        int files = editedFiles(context).size();
        return (reason == null ? "" : "'" + reason + "' · ")
                + "실패 " + failures + "번 → 파일 " + files + "개 수정 → " + elapsed() + " 만에 " + doneWord;
    }

    Map<String, Object> details(DetectionContext context, String command) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("command", command);
        details.put("failures", failures);
        details.put("editedFiles", editedFiles(context));
        details.put("elapsedSeconds",
                java.time.Duration.between(firstFailure.finishedAt(), success.finishedAt()).getSeconds());
        String reason = Texts.failureReason(lastFailure.output());
        if (reason != null) {
            details.put("failureReason", reason);
        }
        return details;
    }

    double bonus() {
        return Math.min(failures, 5) * 2 + Math.min(fileChanges.size(), 10);
    }

    /**
     * 같은 키(같은 명령)의 실행을 따라가며 실패 → 성공 구간을 찾는다.
     * 그 사이에 실제 파일 변경이 없으면(재실행만으로 통과한 flaky 등) 세지 않는다.
     */
    static List<FailureRecovery> find(DetectionContext context, java.util.function.Function<CommandRun, String> keyOf) {
        List<FailureRecovery> found = new ArrayList<>();
        Map<String, CommandRun[]> openFailures = new LinkedHashMap<>(); // key → [first, last]
        Map<String, Integer> failureCounts = new LinkedHashMap<>();
        for (CommandRun run : context.commandRuns()) {
            if (!run.completed()) {
                continue;
            }
            String key = keyOf.apply(run);
            if (key == null) {
                continue;
            }
            if (run.failed()) {
                CommandRun[] span = openFailures.computeIfAbsent(key, k -> new CommandRun[] {run, run});
                span[1] = run;
                failureCounts.merge(key, 1, Integer::sum);
                continue;
            }
            CommandRun[] span = openFailures.remove(key);
            int failures = failureCounts.getOrDefault(key, 0);
            failureCounts.remove(key);
            if (span == null) {
                continue;
            }
            List<Integer> changes = context.fileChangesBetween(span[0].resultIndex(), run.callIndex());
            if (!changes.isEmpty()) {
                found.add(new FailureRecovery(span[0], span[1], run, failures, changes));
            }
        }
        return found;
    }
}
