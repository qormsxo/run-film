package dev.runfilm.highlight;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.common.Lang;
import dev.runfilm.highlight.detector.DetectionContext;
import dev.runfilm.highlight.detector.TestRuns;
import dev.runfilm.highlight.detector.TestRuns.TestRun;
import dev.runfilm.highlight.narration.HighlightNarrator;
import dev.runfilm.highlight.narration.Narration;
import dev.runfilm.highlight.narration.Story;
import dev.runfilm.highlight.narration.StoryTeller;
import dev.runfilm.highlight.selection.HighlightSelector;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.EventSource;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.judgment.JudgmentHighlights;
import dev.runfilm.judgment.JudgmentSummary;
import dev.runfilm.judgment.TurnAnalyzer;
import dev.runfilm.judgment.TurnOutcome;
import dev.runfilm.judgment.UserTurn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 타임라인 → 사용자 턴 분류 → 턴마다 결과(근거) 계산 → 하이라이트 후보 → 2분 분량 선정 → (선택) 문구 다시 쓰기.
 *
 * <p>필름의 주인공은 사용자의 판단이다. AI 출력은 "본 것"(맥락)과 "바뀐 것"(근거)으로만 쓴다.
 */
@Component
public class HighlightEngine {

    private static final Logger log = LoggerFactory.getLogger(HighlightEngine.class);

    private final HighlightProperties properties;
    private final RouteExtractor routeExtractor;
    private final TurnAnalyzer turnAnalyzer;
    private final HighlightSelector selector;
    private final HighlightNarrator narrator;
    private final StoryTeller storyTeller;

    /** Spring용. narrator 빈이 없어도 된다. */
    @Autowired
    public HighlightEngine(HighlightProperties properties, RouteExtractor routeExtractor, TurnAnalyzer turnAnalyzer,
                           HighlightSelector selector, ObjectProvider<HighlightNarrator> narrators,
                           ObjectProvider<StoryTeller> storyTellers) {
        this(properties, routeExtractor, turnAnalyzer, selector, narrators.orderedStream().toList(),
                storyTellers.getIfAvailable());
    }

    /**
     * @param narrators 등록된 narrator. {@code llm-narration=true}일 때 정확히 하나 있어야 한다.
     * @param storyTeller 단계별 이야기를 쓰는 AI. 없으면 null.
     */
    public HighlightEngine(HighlightProperties properties, RouteExtractor routeExtractor, TurnAnalyzer turnAnalyzer,
                           HighlightSelector selector, List<HighlightNarrator> narrators, StoryTeller storyTeller) {
        this.properties = properties;
        this.routeExtractor = routeExtractor;
        this.turnAnalyzer = turnAnalyzer;
        this.selector = selector;
        this.storyTeller = properties.llmNarration() ? storyTeller : null;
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

    /** 규칙 분류만 쓰는 엔진 (Spring 밖, 테스트용) */
    public static HighlightEngine ruleBased(HighlightProperties properties, List<HighlightNarrator> narrators) {
        return new HighlightEngine(properties, new RouteExtractor(), TurnAnalyzer.ruleBased(), new HighlightSelector(),
                narrators, null);
    }

    /** @param timeline {@link dev.runfilm.ingest.timeline.TimelineMerger}가 만든 시간순 타임라인 */
    public HighlightReel build(List<TimelineEvent> timeline) {
        return build(timeline, true);
    }

    /** @param summarize 올린 사람이 AI 요약에 동의했나. false면 AI를 부르지 않는다. */
    public HighlightReel build(List<TimelineEvent> timeline, boolean summarize) {
        return build(timeline, summarize, Lang.KO);
    }

    /** @param lang AI가 쓸 문장의 언어 */
    public HighlightReel build(List<TimelineEvent> timeline, boolean summarize, Lang lang) {
        DetectionContext context = new DetectionContext(timeline, properties, routeExtractor);
        List<TestRun> testRuns = TestRuns.from(context);
        List<UserTurn> turns = turnAnalyzer.analyze(timeline);
        Map<Integer, TurnOutcome> outcomes = new HashMap<>();
        for (UserTurn turn : turns) {
            outcomes.put(turn.index(), TurnOutcome.of(turn, context, testRuns));
        }

        List<Highlight> candidates = JudgmentHighlights.candidates(turns, outcomes, timeline);
        int commits = (int) timeline.stream().filter(e -> e.source() == EventSource.GIT).count();
        boolean useAi = summarize;
        if (storyTeller != null && summarize) {
            try {
                Story story = storyTeller.tell(turns, outcomes, candidates, lang);
                if (story != null) {
                    List<Highlight> told = storyHighlights(story, candidates);
                    JudgmentSummary summary = JudgmentSummary.of(turns, outcomes, commits, testRuns, story.offTopic());
                    return new HighlightReel(told, told.stream().mapToInt(Highlight::durationSeconds).sum(),
                            candidates.size(), true, summary.withoutText(), turns, outcomes, story);
                }
            } catch (RuntimeException e) {
                log.warn("단계별 요약 실패, 원문을 그대로 씁니다: {}", e.getMessage());
                useAi = false;   // AI를 부를 수 없는 상태이므로 하나씩 다시 시도하지 않는다
            }
        }

        List<Highlight> selected = selector.select(candidates, properties);
        boolean narrated = false;
        // 하나씩 요약하는 narrator는 한국어만 쓴다. 영어 필름에서 이야기를 못 만들면 원문을 보여 준다
        if (narrator != null && useAi && lang == Lang.KO) {
            List<Highlight> rewritten = new ArrayList<>(selected.size());
            for (Highlight highlight : selected) {
                Highlight result = narrate(highlight, context);
                narrated |= result != highlight;
                rewritten.add(result);
            }
            selected = rewritten;
        }
        int totalSeconds = selected.stream().mapToInt(Highlight::durationSeconds).sum();
        JudgmentSummary summary = JudgmentSummary.of(turns, outcomes, commits, testRuns);
        return new HighlightReel(selected, totalSeconds, candidates.size(), narrated, summary, turns, outcomes, null);
    }

    private List<Highlight> storyHighlights(Story story, List<Highlight> candidates) {
        Map<Object, Highlight> byTurn = new HashMap<>();
        candidates.forEach(h -> byTurn.put(h.details().get("turn"), h));
        int count = story.stages().stream().mapToInt(s -> s.items().size()).sum();
        int seconds = Math.clamp(properties.targetSeconds() / count, 6, 12);
        List<Highlight> told = new ArrayList<>();
        for (int i = 0; i < story.stages().size(); i++) {
            for (Story.Item item : story.stages().get(i).items()) {
                told.add(JudgmentHighlights.withoutText(byTurn.get(item.turn()), i, item.situation(), item.decision(),
                        seconds).withOffset(told.size() * seconds));
            }
        }
        return told;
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
            Highlight result = title.equals(highlight.title()) && description.equals(highlight.description())
                    ? highlight : highlight.withText(title, description);
            Map<String, Object> summary = new LinkedHashMap<>();
            if (!isBlank(narration.sawSummary())) {
                summary.put("saw", narration.sawSummary());
            }
            if (!isBlank(narration.askedSummary())) {
                summary.put("asked", narration.askedSummary());
            }
            return summary.isEmpty() ? result : result.withDetail("summary", summary);
        } catch (RuntimeException e) {
            log.warn("하이라이트 문구 생성 실패, 원문을 그대로 씁니다: {}", e.getMessage());
            return highlight;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
