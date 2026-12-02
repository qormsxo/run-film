package dev.runfilm.highlight;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.highlight.detector.TestRuns.TestRun;

/**
 * 필름 맨 위에 보여 줄 프로젝트 요약. 선정된 하이라이트가 아니라 타임라인 전체에서 센다.
 *
 * @param apiRoutes   만든 API (처음 나온 순서, 메서드 + 경로)
 * @param testRuns    테스트 명령 실행 횟수
 * @param latestTest  마지막 테스트 실행. 없으면 null.
 * @param largestTest 출력에서 읽은 테스트 수 중 가장 큰 값 (테스트가 몇 개까지 늘었는지). 읽은 적 없으면 null.
 */
public record ProjectSummary(List<String> apiRoutes, int testRuns, int testRunsPassed, int testRunsFailed,
                             TestRun latestTest, Integer largestTest) {

    public static final int MAX_LISTED_ROUTES = 50;

    public ProjectSummary {
        apiRoutes = List.copyOf(apiRoutes);
    }

    public static ProjectSummary of(List<String> apiRoutes, List<TestRun> runs) {
        int passed = (int) runs.stream().filter(TestRun::passed).count();
        Integer largest = runs.stream()
                .map(TestRun::total)
                .filter(java.util.Objects::nonNull)
                .max(Integer::compare)
                .orElse(null);
        return new ProjectSummary(apiRoutes, runs.size(), passed, runs.size() - passed,
                runs.isEmpty() ? null : runs.getLast(), largest);
    }

    /** 필름 stats에 넣는 형태 */
    public Map<String, Object> toStats() {
        Map<String, Object> tests = new LinkedHashMap<>();
        tests.put("runs", testRuns);
        tests.put("passedRuns", testRunsPassed);
        tests.put("failedRuns", testRunsFailed);
        if (largestTest != null) {
            tests.put("largestCount", largestTest);
        }
        if (latestTest != null) {
            tests.put("latest", latestTest.badge());
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("apis", apiRoutes.size());
        stats.put("apiRoutes", apiRoutes.size() > MAX_LISTED_ROUTES ? apiRoutes.subList(0, MAX_LISTED_ROUTES) : apiRoutes);
        stats.put("tests", tests);
        return stats;
    }
}
