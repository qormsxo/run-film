package dev.runfilm.highlight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.runfilm.highlight.narration.HighlightNarrator;
import dev.runfilm.highlight.narration.Narration;
import dev.runfilm.ingest.claudecode.ClaudeCodeSessionParser;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.session.SessionParserProperties;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.ingest.timeline.TimelineMerger;
import dev.runfilm.judgment.JudgmentSummary;
import dev.runfilm.judgment.TurnType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 세션 로그 골든 파일 + 커밋으로 전체 흐름(파싱 → 병합 → 턴 분류 → 근거 → 선정 → 문구)을 확인한다.
 *
 * <p>골든 파일의 사용자 흐름: "로그인 API 만들어 줘" → (AI가 테스트 실패 후 고쳐서 통과, README를 쓰려다 거부당하고 중단됨)
 * → "README는 내가 쓸게. 대신 커밋해 줘" → "/review PR 12 보안 위주로"
 */
class HighlightEngineTest {

    static final HighlightProperties NARRATION_ON =
            new HighlightProperties(null, null, null, null, true);

    List<TimelineEvent> timeline;

    @BeforeEach
    void buildTimeline() throws IOException {
        List<TimelineEvent> session;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/claudecode/session-basic.jsonl")) {
            session = new ClaudeCodeSessionParser(SessionParserProperties.defaults()).parse(in, "s").events();
        }
        List<GitCommit> commits = List.of(
                commit("2", "10:00:47", "feat: 로그인 API", List.of(
                        TimelineBuilder.added("src/main/java/demo/AuthController.java", 8))));
        timeline = new TimelineMerger().merge(session, commits);
    }

    static GitCommit commit(String n, String time, String subject, List<GitFileChange> files) {
        Instant at = Instant.parse("2026-11-30T" + time + "Z");
        return new GitCommit(n.repeat(40), List.of(), "Tester", at, at, ZoneOffset.UTC, subject, files, List.of(), List.of());
    }

    HighlightReel ruleReel() {
        return HighlightEngine.ruleBased(HighlightProperties.defaults(), List.of()).build(timeline);
    }

    @Test
    void 사용자_턴마다_판단_하이라이트를_만든다() {
        HighlightReel reel = ruleReel();

        assertThat(reel.turns()).hasSize(3);
        assertThat(reel.highlights()).extracting(Highlight::kind)
                .containsExactly(HighlightKind.REQUEST, HighlightKind.DECISION, HighlightKind.REQUEST);
        assertThat(reel.highlights()).extracting(Highlight::title)
                .containsExactly("요청", "거절과 결정 · 거절", "요청");
        assertThat(reel.highlights().get(1).description()).isEqualTo("README는 내가 쓸게. 대신 커밋해 줘");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 본_것_요구한_것_바뀐_것을_details에_담는다() {
        Highlight first = ruleReel().highlights().getFirst();

        @SuppressWarnings("unchecked")
        Map<String, Object> asked = (Map<String, Object>) first.details().get("asked");
        @SuppressWarnings("unchecked")
        Map<String, Object> changed = (Map<String, Object>) first.details().get("changed");
        assertThat(asked.get("text")).isEqualTo("로그인 API 만들어 줘\n비밀번호는 bcrypt로");
        assertThat((List<Object>) changed.get("files")).contains("src/main/java/demo/AuthController.java");
        assertThat((List<Object>) changed.get("commits")).containsExactly("2222222 feat: 로그인 API");
        // AI가 테스트를 한 번 실패한 뒤 고쳐서 통과시켰다
        @SuppressWarnings("unchecked")
        Map<String, Object> testAfter = (Map<String, Object>) changed.get("testAfter");
        assertThat(testAfter.get("status")).isEqualTo("PASSED");
        assertThat(first.details()).containsKey("testBadge");
    }

    @Test
    void 거절_턴은_사용자가_본_AI_출력을_근거로_가진다() {
        Highlight rejection = ruleReel().highlights().get(1);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> saw = (List<Map<String, Object>>) rejection.details().get("saw");
        assertThat(saw).extracting(m -> m.get("kind")).contains("REJECTED_TOOL");
        @SuppressWarnings("unchecked")
        List<String> signals = (List<String>) rejection.details().get("signals");
        assertThat(signals).contains("INTERRUPTED_BEFORE", "TOOL_REJECTED");
    }

    @Test
    void 판단_요약_지표를_만든다() {
        JudgmentSummary summary = ruleReel().summary();

        assertThat(summary.requests()).isEqualTo(3);
        assertThat(summary.rejections()).isEqualTo(1);
        assertThat(summary.judgments()).isEqualTo(1);
        assertThat(summary.firstRequest().text()).startsWith("로그인 API 만들어 줘");
        assertThat(summary.turningPoints()).extracting(JudgmentSummary.Moment::type).containsExactly("REJECT");
        assertThat(summary.finalState()).containsEntry("commits", 1);
        assertThat(summary.toStats()).containsEntry("judgmentRatio", 0.33);
    }

    @Test
    void 거절이_요청보다_점수가_높다() {
        List<Highlight> highlights = ruleReel().highlights();

        assertThat(highlights.get(1).score()).isGreaterThan(highlights.get(2).score());
        assertThat(highlights.get(1).kind().name()).isEqualTo(TurnType.DECISION.name());
    }

    @Test
    void narrator가_빈_값을_주면_규칙_기반_문구를_유지한다() {
        HighlightNarrator narrator = (highlight, evidence) -> new Narration("  ", null);
        HighlightReel rule = ruleReel();

        HighlightReel reel = HighlightEngine.ruleBased(NARRATION_ON, List.of(narrator)).build(timeline);

        assertThat(reel.highlights()).extracting(Highlight::title)
                .isEqualTo(rule.highlights().stream().map(Highlight::title).toList());
    }

    @Test
    void narrator가_실패해도_규칙_기반_문구로_필름을_만든다() {
        List<String> called = new ArrayList<>();
        HighlightNarrator flaky = (highlight, evidence) -> {
            called.add(highlight.title());
            if (highlight.kind() == HighlightKind.DECISION) {
                throw new IllegalStateException("LLM timeout");
            }
            return new Narration("다시 쓴 제목", null);
        };

        HighlightReel reel = HighlightEngine.ruleBased(NARRATION_ON, List.of(flaky)).build(timeline);

        assertThat(called).hasSize(3);
        assertThat(reel.highlights()).extracting(Highlight::title)
                .containsExactly("다시 쓴 제목", "거절과 결정 · 거절", "다시 쓴 제목");
        assertThat(reel.narrated()).isTrue();
    }

    @Test
    void 요약을_더해도_원문은_남는다() {
        HighlightNarrator narrator = (highlight, evidence) -> Narration.summary(null, "로그인 기능을 요구함");

        Highlight first = HighlightEngine.ruleBased(NARRATION_ON, List.of(narrator)).build(timeline).highlights().getFirst();

        assertThat(first.details().get("summary")).isEqualTo(Map.of("asked", "로그인 기능을 요구함"));
        assertThat(first.details().get("asked")).isEqualTo(ruleReel().highlights().getFirst().details().get("asked"));
    }

    @Test
    void 올린_사람이_동의하지_않으면_AI를_부르지_않는다() {
        HighlightNarrator narrator = (highlight, evidence) -> {
            throw new AssertionError("부르면 안 된다");
        };

        HighlightEngine.ruleBased(NARRATION_ON, List.of(narrator)).build(timeline, false);
    }

    @Test
    void narrator를_끄면_등록돼_있어도_호출하지_않는다() {
        List<String> called = new ArrayList<>();
        HighlightNarrator narrator = (highlight, evidence) -> {
            called.add(highlight.title());
            return new Narration("x", "y");
        };

        HighlightEngine.ruleBased(HighlightProperties.defaults(), List.of(narrator)).build(timeline);

        assertThat(called).isEmpty();
    }

    @Test
    void narrator를_켰는데_구현이_없으면_시작할_때_실패한다() {
        assertThatThrownBy(() -> HighlightEngine.ruleBased(NARRATION_ON, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("llm-narration");
    }

    @Test
    void 빈_타임라인이면_빈_필름() {
        HighlightReel reel = HighlightEngine.ruleBased(HighlightProperties.defaults(), List.of()).build(List.of());

        assertThat(reel.highlights()).isEmpty();
        assertThat(reel.totalSeconds()).isZero();
        assertThat(reel.summary().requests()).isZero();
    }

    HighlightReel storyReel(String plan) {
        return new HighlightEngine(NARRATION_ON, new dev.runfilm.ingest.git.route.RouteExtractor(),
                dev.runfilm.judgment.TurnAnalyzer.ruleBased(), new dev.runfilm.highlight.selection.HighlightSelector(),
                List.of((h, e) -> null),
                new dev.runfilm.highlight.narration.StoryTeller((rules, content, max) -> content.startsWith("<기록>")
                        ? plan : "{\"situation\":\"AI가 코드를 만듦\",\"decision\":\"다음 작업을 요구함\"}")).build(timeline);
    }

    static final String STORY = """
            {"offTopic":[],"project":"로그인 서비스","stages":[
            {"title":"로그인","summary":"로그인을 정함","turns":[0,1,2]}]}""";

    @Test
    void 이야기로_요약한_필름에는_대화_원문이_없다() {
        HighlightReel reel = storyReel(STORY);

        assertThat(reel.story().project()).isEqualTo("로그인 서비스");
        assertThat(reel.highlights()).hasSize(3).allSatisfy(h -> {
            assertThat(h.title()).isEqualTo("다음 작업을 요구함");
            assertThat(h.details()).doesNotContainKeys("saw", "asked", "signals");
        });
        String shown = reel.highlights() + " " + reel.summary().toStats() + reel.story().toStats();
        for (var turn : reel.turns()) {
            assertThat(shown).doesNotContain(turn.text());
        }
        assertThat(shown).doesNotContain("aiReply").doesNotContain("phrase");
        assertThat(reel.totalSeconds()).isLessThanOrEqualTo(120);
    }

    @Test
    void 프로젝트와_상관없는_턴은_지표에서_빼되_바뀐_파일은_남긴다() {
        HighlightReel rule = ruleReel();
        JudgmentSummary all = JudgmentSummary.of(rule.turns(), rule.outcomes(), 1, List.of());
        JudgmentSummary relevant = JudgmentSummary.of(rule.turns(), rule.outcomes(), 1, List.of(), java.util.Set.of(2));

        assertThat(relevant.requests()).isEqualTo(all.requests() - 1);
        assertThat(relevant.finalState()).isEqualTo(all.finalState());
    }

    @Test
    void AI_답을_쓸_수_없으면_원래_방식으로_만든다() {
        assertThat(storyReel("몰라").story()).isNull();
        assertThat(storyReel("몰라").highlights()).hasSameSizeAs(ruleReel().highlights());
    }
}
