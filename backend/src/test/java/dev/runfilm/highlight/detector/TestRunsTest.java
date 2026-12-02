package dev.runfilm.highlight.detector;

import static dev.runfilm.highlight.TimelineBuilder.timeline;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.route.RouteExtractor;
import org.junit.jupiter.api.Test;

class TestRunsTest {

    @Test
    void 도구별_요약_줄에서_전체와_실패_수를_읽는다() {
        assertThat(TestRuns.counts("> Task :test\n33 tests completed, 1 failed")).containsExactly(33, 1);
        assertThat(TestRuns.counts("BUILD SUCCESSFUL\n12 tests completed")).containsExactly(12, 0);
        assertThat(TestRuns.counts("Tests run: 5, Failures: 1, Errors: 0, Skipped: 0\nTests run: 40, Failures: 2, Errors: 1"))
                .containsExactly(40, 3);
        assertThat(TestRuns.counts("Tests:       2 failed, 18 passed, 20 total")).containsExactly(20, 2);
        assertThat(TestRuns.counts(" Tests  1 failed | 41 passed (42)")).containsExactly(42, 1);
        assertThat(TestRuns.counts("========= 3 failed, 47 passed in 2.31s =========")).containsExactly(50, 3);
        assertThat(TestRuns.counts("============ 8 passed in 0.12s ============")).containsExactly(8, 0);
    }

    @Test
    void 개수를_알_수_없으면_null() {
        assertThat(TestRuns.counts("BUILD SUCCESSFUL in 4s")).isNull();
        assertThat(TestRuns.counts("")).isNull();
        assertThat(TestRuns.counts(null)).isNull();
        assertThat(TestRuns.counts("we passed the review in 2s")).isNull();
    }

    @Test
    void 완료된_테스트_명령만_골라_결과와_개수를_담는다() {
        var events = timeline()
                .command("./gradlew test", 1, "> Task :test FAILED\n3 tests completed, 1 failed")
                .command("npm run build", 0, "built")
                .rejectedCommand("./gradlew test")
                .command("./gradlew test", 0, "BUILD SUCCESSFUL")
                .build();

        List<TestRuns.TestRun> runs = TestRuns.from(new DetectionContext(events, HighlightProperties.defaults(), new RouteExtractor()));

        assertThat(runs).extracting(TestRuns.TestRun::passed).containsExactly(false, true);
        assertThat(runs.get(0).total()).isEqualTo(3);
        assertThat(runs.get(0).failed()).isEqualTo(1);
        assertThat(runs.get(1).total()).isNull();
        assertThat(runs.get(0).badge()).containsEntry("status", "FAILED").containsEntry("command", "gradlew test")
                .containsEntry("total", 3).containsEntry("failed", 1);
        assertThat(runs.get(1).badge()).containsEntry("status", "PASSED").doesNotContainKey("total");
    }
}
