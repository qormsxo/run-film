package dev.runfilm.highlight.detector;

import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import org.springframework.stereotype.Component;

/**
 * 테스트 명령이 실패하다가, 코드를 고친 뒤 통과한 순간.
 * 테스트 명령끼리는 같은 묶음으로 본다 (예: 실패한 {@code ./gradlew test}가 필터를 바꾼 {@code ./gradlew test --tests X}로 통과).
 */
@Component
public class TestRedToGreenDetector implements HighlightDetector {

    static final double BASE_SCORE = 80;
    private static final String TEST_KEY = "test";

    @Override
    public List<Highlight> detect(DetectionContext context) {
        return FailureRecovery.find(context, run -> CommandClassifier.isTest(run.command()) ? TEST_KEY : null)
                .stream()
                .map(recovery -> toHighlight(context, recovery))
                .toList();
    }

    private static Highlight toHighlight(DetectionContext context, FailureRecovery recovery) {
        String label = CommandClassifier.testLabel(recovery.success().command());
        return Highlight.candidate(
                HighlightKind.TEST_RED_TO_GREEN,
                recovery.success().finishedAt(),
                "테스트 실패 → 통과: " + label,
                recovery.description(context, "통과"),
                recovery.diff(context),
                BASE_SCORE + recovery.bonus(),
                recovery.success().resultIndex(),
                recovery.evidence(),
                recovery.details(context, label));
    }
}
