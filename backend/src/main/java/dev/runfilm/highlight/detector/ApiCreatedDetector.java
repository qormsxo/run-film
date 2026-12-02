package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * API 라우트가 처음 등장한 순간.
 *
 * <p>두 곳에서 찾는다: 커밋의 새 라우트(가장 정확), 세션에서 에이전트가 파일을 통째로 쓴 순간(커밋보다 빠름).
 * 같은 라우트(메서드 + 경로)는 처음 한 번만 센다. 프로젝트 전체의 첫 API는 점수와 재생 시간을 높인다.
 * 세션의 Edit은 코드 조각만 있어 클래스 prefix를 알 수 없으므로 쓰지 않고, 그 변경은 커밋에서 잡는다.
 */
@Component
public class ApiCreatedDetector implements HighlightDetector {

    static final double FIRST_API_SCORE = 100;
    static final double API_SCORE = 40;

    @Override
    public List<Highlight> detect(DetectionContext context) {
        List<Highlight> highlights = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<TimelineEvent> timeline = context.timeline();

        for (int i = 0; i < timeline.size(); i++) {
            TimelineEvent event = timeline.get(i);
            List<ApiRoute> found = routesIn(context, i, event);
            List<ApiRoute> created = found.stream().filter(r -> seen.add(r.key())).toList();
            if (created.isEmpty()) {
                continue;
            }
            boolean first = highlights.isEmpty();
            highlights.add(toHighlight(event, i, created, first));
        }
        return highlights;
    }

    private static List<ApiRoute> routesIn(DetectionContext context, int index, TimelineEvent event) {
        if (event.detail() instanceof EventDetail.Commit commit) {
            return commit.commit().newRoutes();
        }
        if (event.type() == EventType.FILE_WRITE && context.isAppliedFileChange(index) && event.filePath() != null
                && context.routeExtractor().supports(event.filePath())) {
            Object content = DetectionContext.attributes(event).get("content");
            if (content instanceof String source) {
                return context.routeExtractor().extract(event.filePath(), source);
            }
        }
        return List.of();
    }

    private static Highlight toHighlight(TimelineEvent event, int index, List<ApiRoute> created, boolean first) {
        List<String> keys = created.stream().map(ApiRoute::key).toList();
        String routes = Texts.listWithMore(keys, 1);
        String title = (first ? "첫 API: " : "API 추가: ") + routes;

        DiffSummary diff;
        String where;
        if (event.detail() instanceof EventDetail.Commit commitDetail) {
            GitCommit commit = commitDetail.commit();
            Set<String> routeFiles = new HashSet<>(created.stream().map(ApiRoute::file).toList());
            diff = Diffs.fromCommit(commit, f -> !PathFilters.isNoise(f.path()), Diffs.ROUTE_LINE);
            where = "커밋 " + commit.shortSha() + " · " + commit.subject();
            if (routeFiles.size() == 1) {
                where = Texts.fileName(routeFiles.iterator().next()) + " · " + where;
            }
        } else {
            diff = Diffs.fromSessionEvents(List.of(event), Diffs.ROUTE_LINE);
            where = Texts.fileName(event.filePath()) + " 작성";
        }
        String description = where + " · 엔드포인트 " + created.size() + "개"
                + (created.size() > 1 ? " (" + Texts.listWithMore(keys, 3) + ")" : "");

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("first", first);
        details.put("routes", keys);
        details.put("framework", created.getFirst().framework().name());

        double score = first ? FIRST_API_SCORE : API_SCORE + 4 * Math.min(created.size(), 5);
        Highlight highlight = Highlight.candidate(HighlightKind.API_CREATED, event.occurredAt(), title, description,
                diff, score, index, List.of(index), details);
        return first ? highlight.withDuration(12) : highlight;
    }
}
