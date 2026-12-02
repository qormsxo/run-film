package dev.runfilm.highlight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import dev.runfilm.highlight.narration.HighlightNarrator;
import dev.runfilm.highlight.narration.Narration;
import dev.runfilm.ingest.claudecode.ClaudeCodeSessionParser;
import dev.runfilm.ingest.claudecode.SessionParserProperties;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.ingest.timeline.TimelineMerger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 세션 로그 골든 파일 + 커밋 몇 개로 전체 흐름(파싱 → 병합 → 탐지 → 선정 → 문구)을 확인한다. */
class HighlightEngineTest {

    static final HighlightProperties NARRATION_ON =
            new HighlightProperties(null, null, null, null, null, null, null, null, true);

    List<TimelineEvent> timeline;

    @BeforeEach
    void buildTimeline() throws IOException {
        List<TimelineEvent> session;
        try (InputStream in = getClass().getResourceAsStream("/fixtures/claudecode/session-basic.jsonl")) {
            session = new ClaudeCodeSessionParser(SessionParserProperties.defaults()).parse(in, "s").events();
        }
        List<GitCommit> commits = List.of(
                commit("1", "09:00:00", "init", List.of(
                        TimelineBuilder.added("backend/build.gradle.kts", 30),
                        TimelineBuilder.added("backend/src/main/java/demo/App.java", 12),
                        TimelineBuilder.added("frontend/package.json", 20),
                        TimelineBuilder.added("frontend/src/main.tsx", 10))),
                commit("2", "10:00:47", "feat: 로그인 API", List.of(
                        TimelineBuilder.added("src/main/java/demo/AuthController.java", 8))),
                commit("3", "11:00:00", "refactor: 인증 계층 분리", List.of(
                        TimelineBuilder.modified("src/main/java/demo/AuthService.java", 150, 120),
                        TimelineBuilder.modified("src/main/java/demo/AuthController.java", 20, 30))));
        timeline = new TimelineMerger().merge(session, commits);
    }

    static GitCommit commit(String n, String time, String subject, List<GitFileChange> files) {
        Instant at = Instant.parse("2026-11-30T" + time + "Z");
        return new GitCommit(n.repeat(40), List.of(), "Tester", at, at, ZoneOffset.UTC, subject, files, List.of(), List.of());
    }

    @Test
    void 타임라인에서_하이라이트를_찾아_시간순으로_배치한다() {
        HighlightReel reel = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of())
                .build(timeline);

        assertThat(reel.highlights())
                .extracting(Highlight::kind, Highlight::title)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(HighlightKind.NEW_MODULE, "새 모듈: backend, frontend"),
                        org.assertj.core.groups.Tuple.tuple(HighlightKind.API_CREATED, "첫 API: POST /api/auth/login"),
                        org.assertj.core.groups.Tuple.tuple(HighlightKind.TEST_RED_TO_GREEN, "테스트 실패 → 통과: gradlew test"),
                        org.assertj.core.groups.Tuple.tuple(HighlightKind.LARGE_REFACTOR, "큰 리팩터링: refactor: 인증 계층 분리"));
        assertThat(reel.candidateCount()).isEqualTo(4);
        assertThat(reel.totalSeconds()).isEqualTo(8 + 12 + 12 + 10);
        assertThat(reel.highlights()).extracting(Highlight::offsetSeconds).containsExactly(0, 8, 20, 32);
        assertThat(reel.narrated()).isFalse();
    }

    @Test
    void 프로젝트_요약과_장면별_테스트_배지를_만든다() {
        HighlightReel reel = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of())
                .build(timeline);

        assertThat(reel.summary().apiRoutes()).containsExactly("POST /api/auth/login");
        assertThat(reel.summary().testRuns()).isEqualTo(2);
        assertThat(reel.summary().testRunsFailed()).isEqualTo(1);
        assertThat(reel.summary().largestTest()).isEqualTo(3);

        // 09:00 새 모듈과 10:00:03 첫 API는 테스트 전이라 배지가 없다
        assertThat(reel.highlights().get(0).details()).doesNotContainKey("testBadge");
        assertThat(reel.highlights().get(1).details()).doesNotContainKey("testBadge");
        // 테스트 통과 장면과 그 뒤의 리팩터링은 마지막 테스트(통과)를 보여 준다
        assertThat(reel.highlights().get(2).details().get("testBadge"))
                .isEqualTo(java.util.Map.of("status", "PASSED", "command", "gradlew test",
                        "finishedAt", "2026-11-30T10:00:45Z", "total", 3, "failed", 0));
        assertThat(reel.highlights().get(3).details()).containsKey("testBadge");
    }

    @Test
    void 모든_하이라이트에_제목_한_줄_설명_diff_요약이_있다() {
        HighlightReel reel = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of())
                .build(timeline);

        assertThat(reel.highlights()).allSatisfy(h -> {
            assertThat(h.title()).isNotBlank().doesNotContain("\n");
            assertThat(h.description()).isNotBlank().doesNotContain("\n");
            assertThat(h.diff().isEmpty()).isFalse();
            assertThat(h.evidenceIndexes()).contains(h.triggerIndex());
        });
        Highlight redToGreen = reel.highlights().get(2);
        assertThat(redToGreen.description()).isEqualTo("'> Task :test FAILED' · 실패 1번 → 파일 1개 수정 → 25초 만에 통과");
        assertThat(redToGreen.diff().text()).isEqualTo("파일 1개 · +1 −1 (추정)");
        assertThat(redToGreen.diff().excerpt())
                .isEqualTo("-return false;\n+return encoder.matches(raw, hash);");
    }

    @Test
    void narrator를_켜면_제목과_설명만_바꾼다() {
        HighlightNarrator narrator = (highlight, evidence) ->
                new Narration("LLM: " + highlight.kind(), evidence.isEmpty() ? null : "근거 " + evidence.size() + "개");
        HighlightReel rule = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of()).build(timeline);

        HighlightReel reel = HighlightEngine.withDefaultDetectors(NARRATION_ON, List.of(narrator)).build(timeline);

        assertThat(reel.narrated()).isTrue();
        assertThat(reel.highlights()).first().satisfies(h -> {
            assertThat(h.title()).isEqualTo("LLM: NEW_MODULE");
            assertThat(h.description()).isEqualTo("근거 1개");
        });
        for (int i = 0; i < rule.highlights().size(); i++) {
            Highlight before = rule.highlights().get(i);
            Highlight after = reel.highlights().get(i);
            assertThat(after.diff()).isEqualTo(before.diff());
            assertThat(after.evidenceIndexes()).isEqualTo(before.evidenceIndexes());
            assertThat(after.score()).isEqualTo(before.score());
            assertThat(after.offsetSeconds()).isEqualTo(before.offsetSeconds());
        }
    }

    @Test
    void narrator가_빈_값을_주면_규칙_기반_문구를_유지한다() {
        HighlightNarrator narrator = (highlight, evidence) -> new Narration("  ", null);
        HighlightReel rule = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of()).build(timeline);

        HighlightReel reel = HighlightEngine.withDefaultDetectors(NARRATION_ON, List.of(narrator)).build(timeline);

        assertThat(reel.highlights()).extracting(Highlight::title)
                .isEqualTo(rule.highlights().stream().map(Highlight::title).toList());
    }

    @Test
    void narrator가_실패해도_규칙_기반_문구로_필름을_만든다() {
        List<String> called = new ArrayList<>();
        HighlightNarrator flaky = (highlight, evidence) -> {
            called.add(highlight.title());
            if (highlight.kind() == HighlightKind.API_CREATED) {
                throw new IllegalStateException("LLM timeout");
            }
            return new Narration("다시 쓴 제목", null);
        };

        HighlightReel reel = HighlightEngine.withDefaultDetectors(NARRATION_ON, List.of(flaky)).build(timeline);

        assertThat(called).hasSize(4);
        assertThat(reel.highlights()).extracting(Highlight::title).containsExactly(
                "다시 쓴 제목", "첫 API: POST /api/auth/login", "다시 쓴 제목", "다시 쓴 제목");
    }

    @Test
    void narrator를_끄면_등록돼_있어도_호출하지_않는다() {
        List<String> called = new ArrayList<>();
        HighlightNarrator narrator = (highlight, evidence) -> {
            called.add(highlight.title());
            return new Narration("x", "y");
        };

        HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of(narrator)).build(timeline);

        assertThat(called).isEmpty();
    }

    @Test
    void narrator를_켰는데_구현이_없으면_시작할_때_실패한다() {
        assertThatThrownBy(() -> HighlightEngine.withDefaultDetectors(NARRATION_ON, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("llm-narration");
    }

    @Test
    void 빈_타임라인이면_빈_필름() {
        HighlightReel reel = HighlightEngine.withDefaultDetectors(HighlightProperties.defaults(), List.of()).build(List.of());

        assertThat(reel.highlights()).isEmpty();
        assertThat(reel.totalSeconds()).isZero();
    }
}
