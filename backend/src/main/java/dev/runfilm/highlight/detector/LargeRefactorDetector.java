package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.ChangeType;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * 변경 줄 수가 큰 리팩터링 커밋.
 *
 * <p>줄 수만 크면 새 기능 추가와 구분이 안 되므로, 다음 중 하나를 함께 만족해야 한다:
 * 삭제 비율이 높음(기존 코드를 고침), 이름 변경 파일이 많음(구조 이동), 커밋 메시지가 리팩터링.
 * 잠금 파일·빌드 산출물·바이너리는 줄 수에서 뺀다.
 */
@Component
public class LargeRefactorDetector implements HighlightDetector {

    static final double BASE_SCORE = 50;
    private static final Pattern REFACTOR_MESSAGE = Pattern.compile(
            "(?i)^(refactor|restructure|cleanup|clean up|reorganize)\\b|리팩터|리팩토링|구조 ?변경|정리");

    @Override
    public List<Highlight> detect(DetectionContext context) {
        HighlightProperties props = context.properties();
        List<Highlight> highlights = new ArrayList<>();
        List<TimelineEvent> timeline = context.timeline();
        for (int i = 0; i < timeline.size(); i++) {
            if (!(timeline.get(i).detail() instanceof EventDetail.Commit commitDetail)) {
                continue;
            }
            GitCommit commit = commitDetail.commit();
            List<GitFileChange> files = commit.files().stream()
                    .filter(f -> !f.binary() && !PathFilters.isNoise(f.path()))
                    .toList();
            int insertions = files.stream().mapToInt(GitFileChange::insertions).sum();
            int deletions = files.stream().mapToInt(GitFileChange::deletions).sum();
            int renames = (int) files.stream().filter(f -> f.changeType() == ChangeType.RENAMED).count();
            int total = insertions + deletions;
            if (total < props.refactorMinLines()) {
                continue;
            }
            boolean rewritesExisting = deletions >= props.refactorMinDeletionRatio() * total;
            boolean movesFiles = renames >= props.refactorMinRenames();
            boolean saysRefactor = REFACTOR_MESSAGE.matcher(commit.subject()).find();
            if (!rewritesExisting && !movesFiles && !saysRefactor) {
                continue;
            }

            DiffSummary diff = Diffs.fromCommit(commit, f -> !f.binary() && !PathFilters.isNoise(f.path()), null);
            String description = "파일 " + files.size() + "개 · +" + insertions + " −" + deletions
                    + (renames > 0 ? " · 이름 변경 " + renames + "개" : "")
                    + " · 커밋 " + commit.shortSha();

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("sha", commit.sha());
            details.put("changedLines", total);
            details.put("renamedFiles", renames);
            details.put("reasons", reasons(rewritesExisting, movesFiles, saysRefactor));

            // 기준 줄 수의 몇 배인지에 따라 최대 +20
            double size = Math.log((double) total / props.refactorMinLines() + 1) / Math.log(2);
            double score = BASE_SCORE + Math.min(20, size * 8);
            highlights.add(Highlight.candidate(HighlightKind.LARGE_REFACTOR, commit.committedAt(),
                    "큰 리팩터링: " + commit.subject(), description, diff, score, i, List.of(i), details));
        }
        return highlights;
    }

    private static List<String> reasons(boolean rewritesExisting, boolean movesFiles, boolean saysRefactor) {
        List<String> reasons = new ArrayList<>();
        if (rewritesExisting) {
            reasons.add("DELETION_RATIO");
        }
        if (movesFiles) {
            reasons.add("RENAMES");
        }
        if (saysRefactor) {
            reasons.add("COMMIT_MESSAGE");
        }
        return reasons;
    }
}
