package dev.runfilm.highlight.detector;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 세션 로그의 테스트 실행 기록. 필름 요약("테스트 N개")과 장면별 테스트 배지에 쓴다.
 *
 * <p>테스트 개수는 출력에서 읽을 수 있을 때만 채운다 (Gradle, Maven, pytest, Jest, Vitest 요약 줄).
 * 읽을 수 없으면 null로 두고 화면은 "실행 N회"처럼 아는 것만 보여 준다. 숫자를 지어내지 않는다.
 */
public final class TestRuns {

    /**
     * @param total  출력에서 읽은 테스트 수. 모르면 null.
     * @param failed 출력에서 읽은 실패 수. 모르면 null.
     */
    public record TestRun(int resultIndex, Instant finishedAt, String label, boolean passed,
                          Integer total, Integer failed) {

        /** 하이라이트 details에 넣는 배지 형태 */
        public Map<String, Object> badge() {
            Map<String, Object> badge = new LinkedHashMap<>();
            badge.put("status", passed ? "PASSED" : "FAILED");
            badge.put("command", label);
            badge.put("finishedAt", finishedAt.toString());
            if (total != null) {
                badge.put("total", total);
            }
            if (failed != null) {
                badge.put("failed", failed);
            }
            return badge;
        }
    }

    private static final Pattern GRADLE = Pattern.compile("(\\d+) tests? completed(?:, (\\d+) failed)?");
    private static final Pattern MAVEN = Pattern.compile("Tests run: (\\d+), Failures: (\\d+), Errors: (\\d+)");
    private static final Pattern JEST = Pattern.compile(
            "Tests:\\s+(?:(\\d+) failed, )?(?:\\d+ skipped, )?(?:\\d+ todo, )?(?:(\\d+) passed, )?(\\d+) total");
    private static final Pattern VITEST = Pattern.compile("Tests\\s+(?:(\\d+) failed \\| )?(\\d+) passed");
    private static final Pattern PYTEST_LINE = Pattern.compile("(?m)^=*\\s*.*\\b\\d+ (?:passed|failed)\\b.*\\bin [\\d.]+s\\b.*$");
    private static final Pattern PYTEST_PASSED = Pattern.compile("(\\d+) passed");
    private static final Pattern PYTEST_FAILED = Pattern.compile("(\\d+) failed");

    private TestRuns() {
    }

    /** 결과 순서대로의 테스트 실행 (거부·중단된 실행 제외) */
    public static List<TestRun> from(DetectionContext context) {
        return context.commandRuns().stream()
                .filter(CommandRun::completed)
                .filter(run -> CommandClassifier.isTest(run.command()))
                .map(run -> {
                    int[] counts = counts(run.output());
                    return new TestRun(run.resultIndex(), run.finishedAt(), CommandClassifier.testLabel(run.command()),
                            run.succeeded(),
                            counts == null ? null : counts[0],
                            counts == null ? null : counts[1]);
                })
                .toList();
    }

    /** @return {전체, 실패} 또는 읽을 수 없으면 null. 요약이 여러 번 나오면 마지막 것을 쓴다. */
    static int[] counts(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        int[] found = null;
        Matcher m = GRADLE.matcher(output);
        while (m.find()) {
            found = new int[] {Integer.parseInt(m.group(1)), m.group(2) == null ? 0 : Integer.parseInt(m.group(2))};
        }
        if (found != null) {
            return found;
        }
        m = MAVEN.matcher(output);
        while (m.find()) {
            found = new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) + Integer.parseInt(m.group(3))};
        }
        if (found != null) {
            return found;
        }
        m = JEST.matcher(output);
        while (m.find()) {
            found = new int[] {Integer.parseInt(m.group(3)), m.group(1) == null ? 0 : Integer.parseInt(m.group(1))};
        }
        if (found != null) {
            return found;
        }
        m = VITEST.matcher(output);
        while (m.find()) {
            int failed = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
            found = new int[] {Integer.parseInt(m.group(2)) + failed, failed};
        }
        if (found != null) {
            return found;
        }
        m = PYTEST_LINE.matcher(output);
        while (m.find()) {
            String line = m.group();
            Matcher passed = PYTEST_PASSED.matcher(line);
            Matcher failed = PYTEST_FAILED.matcher(line);
            int p = passed.find() ? Integer.parseInt(passed.group(1)) : 0;
            int f = failed.find() ? Integer.parseInt(failed.group(1)) : 0;
            found = new int[] {p + f, f};
        }
        return found;
    }
}
