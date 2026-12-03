package dev.runfilm.judgment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import dev.runfilm.highlight.detector.TestRuns.TestRun;

/**
 * 필름 맨 위 요약 지표. 면접관이 "AI 결과를 그대로 받아쓰는 사람인지, 리뷰어처럼 판단하는 사람인지"를 볼 숫자.
 *
 * @param requests          요청 수: 사용자 메시지 수 (제안에 동의만 한 메시지 제외)
 * @param approvals         제안에 동의만 한 메시지 수
 * @param corrections       수정 요청이 붙은 턴 수
 * @param correctionKinds   수정 요청 세부 유형별 턴 수
 * @param verifications     검증 요청이 붙은 턴 수
 * @param rejections        AI 제안·작업을 거절한 턴 수 (도구 거부, 작업 중단 후 다른 지시, 계획 반려, "말고" 등)
 * @param decisions         선택지를 고르거나 계획을 승인한 턴 수
 * @param directionChanges  방향 전환 턴 수
 * @param judgments         수정·검증·거절·방향 전환 중 하나라도 붙은 사용자 메시지 수 ("그대로 받지 않은" 요청)
 * @param firstRequest      첫 요청
 * @param turningPoints     처음 요청에서 최종 결과까지 방향을 바꾼 지점 (방향 전환·거절), 시간순 최대 8개
 * @param finalState        마지막 상태: 커밋, 바뀐 파일, 새 API, 마지막 테스트
 */
public record JudgmentSummary(
        int requests,
        int approvals,
        int corrections,
        Map<String, Integer> correctionKinds,
        int verifications,
        int rejections,
        int decisions,
        int directionChanges,
        int judgments,
        Moment firstRequest,
        List<Moment> turningPoints,
        Map<String, Object> finalState) {

    static final int TURNING_POINTS_MAX = 8;
    private static final int TEXT_MAX = 200;

    public record Moment(Instant at, String type, String text) {
    }

    public static JudgmentSummary of(List<UserTurn> turns, Map<Integer, TurnOutcome> outcomes, int commitCount,
                                     List<TestRun> testRuns) {
        return of(turns, outcomes, commitCount, testRuns, Set.of());
    }

    /** @param offTopic 프로젝트와 상관없어 세지 않을 턴. 이 턴에서 바뀐 파일은 최종 결과에 넣는다. */
    public static JudgmentSummary of(List<UserTurn> turns, Map<Integer, TurnOutcome> outcomes, int commitCount,
                                     List<TestRun> testRuns, Set<Integer> offTopic) {
        int requests = 0;
        int approvals = 0;
        int corrections = 0;
        int verifications = 0;
        int rejections = 0;
        int decisions = 0;
        int directions = 0;
        int judgments = 0;
        Map<String, Integer> kinds = new TreeMap<>();
        Moment first = null;
        List<Moment> turning = new ArrayList<>();
        Set<String> files = new LinkedHashSet<>();
        Set<String> routes = new LinkedHashSet<>();

        for (UserTurn turn : turns) {
            if (turn.approval()) {
                approvals++;
                continue;
            }
            TurnOutcome outcome = outcomes.get(turn.index());
            if (outcome != null) {
                outcome.diff().topFiles().forEach(f -> files.add(f.path()));
                routes.addAll(outcome.newRoutes());
            }
            if (offTopic.contains(turn.index())) {
                continue;
            }
            if (turn.kind() == UserTurn.Kind.PROMPT) {
                requests++;
                if (first == null) {
                    first = new Moment(turn.occurredAt(), turn.primary().type().name(), cut(textOf(turn)));
                }
            }
            boolean correction = turn.hasType(TurnType.CORRECTION);
            boolean verification = turn.hasType(TurnType.VERIFICATION);
            boolean rejection = turn.labels().stream()
                    .anyMatch(l -> l.type() == TurnType.DECISION && "REJECT".equals(l.subtype()));
            boolean decision = turn.labels().stream()
                    .anyMatch(l -> l.type() == TurnType.DECISION && !"REJECT".equals(l.subtype()));
            boolean direction = turn.hasType(TurnType.DIRECTION_CHANGE);
            if (correction) {
                corrections++;
                turn.labels().stream().filter(l -> l.type() == TurnType.CORRECTION)
                        .map(TurnLabel::subtype).distinct()
                        .forEach(k -> kinds.merge(k, 1, Integer::sum));
            }
            verifications += verification ? 1 : 0;
            rejections += rejection ? 1 : 0;
            decisions += decision ? 1 : 0;
            directions += direction ? 1 : 0;
            // "요청 N번 중 M번"이 되도록 사용자 메시지만 센다 (AI 질문에 대한 답은 거절·결정 수에만 들어간다)
            if (turn.kind() == UserTurn.Kind.PROMPT && (correction || verification || rejection || direction)) {
                judgments++;
            }
            if ((direction || rejection) && turning.size() < TURNING_POINTS_MAX) {
                turning.add(new Moment(turn.occurredAt(), direction ? TurnType.DIRECTION_CHANGE.name() : "REJECT",
                        cut(textOf(turn))));
            }
        }

        Map<String, Object> finalState = new LinkedHashMap<>();
        finalState.put("commits", commitCount);
        finalState.put("filesTouched", files.size());
        finalState.put("newRoutes", routes.stream().limit(20).toList());
        finalState.put("lastTest", testRuns.isEmpty() ? null : testRuns.getLast().badge());

        return new JudgmentSummary(requests, approvals, corrections, kinds, verifications, rejections, decisions,
                directions, judgments, first, turning, finalState);
    }

    /** 대화 원문을 뺀 요약 */
    public JudgmentSummary withoutText() {
        return new JudgmentSummary(requests, approvals, corrections, correctionKinds, verifications, rejections,
                decisions, directionChanges, judgments, null, List.of(), finalState);
    }

    public Map<String, Object> toStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("requests", requests);
        stats.put("approvals", approvals);
        stats.put("corrections", corrections);
        stats.put("correctionKinds", correctionKinds);
        stats.put("verifications", verifications);
        stats.put("verificationRatio", ratio(verifications, requests));
        stats.put("rejections", rejections);
        stats.put("decisions", decisions);
        stats.put("directionChanges", directionChanges);
        stats.put("judgments", judgments);
        stats.put("judgmentRatio", ratio(judgments, requests));
        stats.put("firstRequest", firstRequest == null ? null : moment(firstRequest));
        stats.put("turningPoints", turningPoints.stream().map(JudgmentSummary::moment).toList());
        stats.put("finalState", finalState);
        return stats;
    }

    private static Map<String, Object> moment(Moment m) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("at", m.at().toString());
        json.put("type", m.type());
        json.put("text", m.text());
        return json;
    }

    private static double ratio(int part, int whole) {
        return whole == 0 ? 0 : Math.round(part * 100.0 / whole) / 100.0;
    }

    static String textOf(UserTurn turn) {
        String text = turn.text().isBlank() ? turn.pastedText() : turn.text();
        return text.strip().replaceAll("\\s+", " ");
    }

    private static String cut(String text) {
        return text.length() <= TEXT_MAX ? text : text.substring(0, TEXT_MAX - 1) + "…";
    }
}
