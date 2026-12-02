package dev.runfilm.highlight;

import java.util.ArrayList;
import java.util.List;

import dev.runfilm.highlight.detector.ApiCreatedDetector;
import dev.runfilm.highlight.detector.DetectionContext;
import dev.runfilm.highlight.detector.ErrorResolvedDetector;
import dev.runfilm.highlight.detector.HighlightDetector;
import dev.runfilm.highlight.detector.LargeRefactorDetector;
import dev.runfilm.highlight.detector.NewModuleDetector;
import dev.runfilm.highlight.detector.TestRedToGreenDetector;
import dev.runfilm.highlight.detector.TestRuns;
import dev.runfilm.highlight.detector.TestRuns.TestRun;
import dev.runfilm.highlight.narration.HighlightNarrator;
import dev.runfilm.highlight.narration.Narration;
import dev.runfilm.highlight.selection.HighlightSelector;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 타임라인 → 후보 탐지 → 2분 분량 선정 → (선택) 문구 다시 쓰기.
 */
@Component
public class HighlightEngine {

    private static final Logger log = LoggerFactory.getLogger(HighlightEngine.class);

    private final HighlightProperties properties;
    private final RouteExtractor routeExtractor;
    private final List<HighlightDetector> detectors;
    private final HighlightSelector selector;
    private final HighlightNarrator narrator;

    /** Spring용. narrator 빈이 없어도 된다. */
    @Autowired
    public HighlightEngine(HighlightProperties properties, RouteExtractor routeExtractor,
                           List<HighlightDetector> detectors, HighlightSelector selector,
                           ObjectProvider<HighlightNarrator> narrators) {
        this(properties, routeExtractor, detectors, selector, narrators.orderedStream().toList());
    }

    /**
     * @param narrators 등록된 narrator. {@code llm-narration=true}일 때 정확히 하나 있어야 한다.
     */
    public HighlightEngine(HighlightProperties properties, RouteExtractor routeExtractor,
                           List<HighlightDetector> detectors, HighlightSelector selector,
                           List<HighlightNarrator> narrators) {
        this.properties = properties;
        this.routeExtractor = routeExtractor;
        this.detectors = List.copyOf(detectors);
        this.selector = selector;
        if (properties.llmNarration()) {
            if (narrators.size() != 1) {
                throw new IllegalStateException("runfilm.highlight.llm-narration=true 이지만 HighlightNarrator 빈이 "
                        + narrators.size() + "개입니다. 정확히 하나를 등록하세요.");
            }
            this.narrator = narrators.getFirst();
        } else {
            this.narrator = null;
        }
    }

    /** 규칙 기반 탐지기 다섯 개로 만든 엔진 (Spring 밖, 테스트용) */
    public static HighlightEngine withDefaultDetectors(HighlightProperties properties, List<HighlightNarrator> narrators) {
        return new HighlightEngine(properties, new RouteExtractor(), List.of(
                new ApiCreatedDetector(),
                new TestRedToGreenDetector(),
                new LargeRefactorDetector(),
                new NewModuleDetector(),
                new ErrorResolvedDetector()), new HighlightSelector(), narrators);
    }

    /** @param timeline {@link dev.runfilm.ingest.timeline.TimelineMerger}가 만든 시간순 타임라인 */
    public HighlightReel build(List<TimelineEvent> timeline) {
        DetectionContext context = new DetectionContext(timeline, properties, routeExtractor);
        List<Highlight> candidates = new ArrayList<>();
        for (HighlightDetector detector : detectors) {
            candidates.addAll(detector.detect(context));
        }

        List<TestRun> testRuns = TestRuns.from(context);
        List<Highlight> selected = selector.select(candidates, properties).stream()
                .map(h -> withTestBadge(h, testRuns))
                .toList();
        boolean narrated = false;
        if (narrator != null) {
            List<Highlight> rewritten = new ArrayList<>(selected.size());
            for (Highlight highlight : selected) {
                Highlight result = narrate(highlight, context);
                narrated |= result != highlight;
                rewritten.add(result);
            }
            selected = rewritten;
        }
        int totalSeconds = selected.stream().mapToInt(Highlight::durationSeconds).sum();
        return new HighlightReel(selected, totalSeconds, candidates.size(), narrated,
                ProjectSummary.of(apiRoutes(candidates), testRuns));
    }

    /** 그 장면 시점(트리거 이벤트)까지의 마지막 테스트 실행을 배지로 붙인다. 그 전에 테스트가 없었으면 붙이지 않는다. */
    private static Highlight withTestBadge(Highlight highlight, List<TestRun> testRuns) {
        TestRun latest = null;
        for (TestRun run : testRuns) {
            if (run.resultIndex() <= highlight.triggerIndex()) {
                latest = run;
            }
        }
        return latest == null ? highlight : highlight.withDetail("testBadge", latest.badge());
    }

    /** 고르기 전 후보 전체에서, 처음 생긴 순서대로 만든 API 목록 */
    private static List<String> apiRoutes(List<Highlight> candidates) {
        java.util.LinkedHashSet<String> routes = new java.util.LinkedHashSet<>();
        candidates.stream()
                .filter(h -> h.kind() == HighlightKind.API_CREATED)
                .sorted(java.util.Comparator.comparingInt(Highlight::triggerIndex))
                .forEach(h -> {
                    if (h.details().get("routes") instanceof List<?> list) {
                        list.forEach(route -> routes.add(String.valueOf(route)));
                    }
                });
        return List.copyOf(routes);
    }

    private Highlight narrate(Highlight highlight, DetectionContext context) {
        List<TimelineEvent> evidence = highlight.evidenceIndexes().stream().map(context::event).toList();
        try {
            Narration narration = narrator.narrate(highlight, evidence);
            if (narration == null) {
                return highlight;
            }
            String title = isBlank(narration.title()) ? highlight.title() : narration.title();
            String description = isBlank(narration.description()) ? highlight.description() : narration.description();
            return highlight.withText(title, description);
        } catch (RuntimeException e) {
            log.warn("하이라이트 문구 생성 실패, 규칙 기반 문구를 씁니다: {}", highlight.title(), e);
            return highlight;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
