package dev.runfilm.highlight.detector;

import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import org.springframework.stereotype.Component;

/**
 * 빌드·실행 명령(gradle build, npm run build, docker compose up 등)이 실패하다가, 코드를 고친 뒤 같은 명령이 성공한 순간.
 * 테스트 명령은 {@link TestRedToGreenDetector}가 맡는다. ls, grep 같은 조회 명령의 실패는 세지 않는다.
 */
@Component
public class ErrorResolvedDetector implements HighlightDetector {

    static final double BASE_SCORE = 60;

    @Override
    public List<Highlight> detect(DetectionContext context) {
        return FailureRecovery.find(context, run -> CommandClassifier.isTest(run.command())
                        ? null
                        : CommandClassifier.errorKey(run.command()))
                .stream()
                .map(recovery -> toHighlight(context, recovery))
                .toList();
    }

    private static Highlight toHighlight(DetectionContext context, FailureRecovery recovery) {
        String label = CommandClassifier.label(recovery.success().command());
        return Highlight.candidate(
                HighlightKind.ERROR_RESOLVED,
                recovery.success().finishedAt(),
                "에러 해결: " + label,
                recovery.description(context, "해결"),
                recovery.diff(context),
                BASE_SCORE + recovery.bonus(),
                recovery.success().resultIndex(),
                recovery.evidence(),
                recovery.details(context, label));
    }
}
