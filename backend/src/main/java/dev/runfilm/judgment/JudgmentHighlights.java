package dev.runfilm.judgment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * 분류된 턴 하나를 하이라이트 후보로 만든다. 한 하이라이트 = "본 것 → 요구한 것 → 바뀐 것".
 *
 * <p>점수 (2분 분량을 고를 때 높은 순):
 * <ul>
 *   <li>기본: 방향 전환 10, 거절 9, 수정 요청 8, 검증 요청 7, 선택 6.5, 요청 5 (세션 첫 요청 7, 나눠서 요청 +1), 계획 승인 4</li>
 *   <li>확신도를 곱한다: × (0.6 + 0.4 × 확신도)</li>
 *   <li>근거가 있으면 더한다: 실패하던 테스트가 통과로 바뀜 +1.5, 테스트를 돌림 +0.5, 파일을 고침 +0.5, 유형이 둘 이상 +0.5</li>
 * </ul>
 * 제안에 동의만 한 턴과 커밋·푸시만 시킨 턴은 후보로 만들지 않는다.
 */
public final class JudgmentHighlights {

    private static final int SAW_TEXT_MAX = 600;
    private static final int ASKED_TEXT_MAX = 1_200;
    private static final int PASTED_TEXT_MAX = 600;
    private static final int RESULT_EVIDENCE_MAX = 12;

    private JudgmentHighlights() {
    }

    public static List<Highlight> candidates(List<UserTurn> turns, Map<Integer, TurnOutcome> outcomes,
                                             List<TimelineEvent> timeline) {
        List<Highlight> candidates = new ArrayList<>();
        for (UserTurn turn : turns) {
            if (turn.approval() || turn.labels().isEmpty() || isRoutine(turn)) {
                continue;
            }
            candidates.add(of(turn, outcomes.get(turn.index()), timeline));
        }
        return candidates;
    }

    /** 대화 원문을 빼고 AI 요약만 남긴 하이라이트. 파일·테스트·커밋 같은 사실은 그대로 둔다. */
    public static Highlight withoutText(Highlight highlight, int stage, String situation, String decision, int seconds) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("saw", situation);
        summary.put("asked", decision);
        Map<String, Object> changed = new LinkedHashMap<>();
        ((Map<?, ?>) highlight.details().get("changed")).forEach((k, v) -> {
            if (!"aiReply".equals(k)) {
                changed.put((String) k, v);
            }
        });
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("turn", highlight.details().get("turn"));
        details.put("stage", stage);
        details.put("primary", withoutPhrase((Map<?, ?>) highlight.details().get("primary")));
        details.put("labels", ((List<?>) highlight.details().get("labels")).stream()
                .map(l -> withoutPhrase((Map<?, ?>) l)).toList());
        details.put("summary", summary);
        details.put("changed", changed);
        if (highlight.details().get("testBadge") != null) {
            details.put("testBadge", highlight.details().get("testBadge"));
        }
        return new Highlight(highlight.kind(), highlight.occurredAt(), decision, decision, highlight.diff(),
                highlight.score(), seconds, highlight.triggerIndex(), highlight.evidenceIndexes(), details, 0);
    }

    private static Map<Object, Object> withoutPhrase(Map<?, ?> label) {
        Map<Object, Object> copy = new LinkedHashMap<>(label);
        copy.remove("phrase");
        return copy;
    }

    private static final Pattern GIT_WORD = Pattern.compile("커밋|푸시|푸쉬|commit|push", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROUTINE_WORDS = Pattern.compile(
            "커밋|푸시|푸쉬|배포|commit|push|deploy|and|please|그리고|하고|해 ?주세요|해 ?줘|해라|해|줘|도|좀|그럼|이제|일단|작업|내용"
                    + "|[\\s\\p{Punct}·]", Pattern.CASE_INSENSITIVE);

    /** "커밋하고 푸시"처럼 판단할 것이 없는 마무리 지시. 붙은 말이 하나라도 더 있으면 해당하지 않는다. */
    static boolean isRoutine(UserTurn turn) {
        String text = turn.text();
        return turn.pastedText().isBlank()
                && turn.labels().stream().allMatch(l -> l.type() == TurnType.REQUEST)
                && GIT_WORD.matcher(text).find()
                && ROUTINE_WORDS.matcher(text).replaceAll("").isEmpty();
    }

    static Highlight of(UserTurn turn, TurnOutcome outcome, List<TimelineEvent> timeline) {
        TurnLabel primary = turn.primary();
        HighlightKind kind = HighlightKind.valueOf(primary.type().name());
        String text = JudgmentSummary.textOf(turn);
        String description = turn.text().isBlank() && !turn.pastedText().isBlank() ? "[붙여 넣은 글] " + text : text;

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("turn", turn.index());
        details.put("primary", label(primary));
        details.put("labels", turn.labels().stream().map(JudgmentHighlights::label).toList());
        details.put("signals", turn.signals().stream().map(Enum::name).sorted().toList());
        details.put("saw", turn.sawIndexes().stream().map(i -> saw(timeline.get(i))).toList());
        Map<String, Object> asked = new LinkedHashMap<>();
        asked.put("kind", turn.kind().name());
        asked.put("text", cut(turn.text().strip(), ASKED_TEXT_MAX));
        asked.put("pasted", turn.pastedText().isBlank() ? null : cut(turn.pastedText().strip(), PASTED_TEXT_MAX));
        asked.put("pastedLength", turn.pastedText().strip().length());
        details.put("asked", asked);
        details.put("changed", outcome.toJson());
        if (outcome.testAfter() != null) {
            details.put("testBadge", outcome.testAfter().badge());
        }

        Set<Integer> evidence = new LinkedHashSet<>(turn.sawIndexes());
        evidence.add(turn.promptIndex());
        turn.resultIndexes().stream().limit(RESULT_EVIDENCE_MAX).forEach(evidence::add);

        return new Highlight(kind, turn.occurredAt(), JudgmentLabels.title(primary), description, outcome.diff(),
                score(turn, outcome), kind.seconds(), turn.promptIndex(), List.copyOf(evidence), details, 0);
    }

    static double score(UserTurn turn, TurnOutcome outcome) {
        TurnLabel primary = turn.primary();
        double base = switch (primary.type()) {
            case DIRECTION_CHANGE -> 10;
            case DECISION -> switch (primary.subtype() == null ? "" : primary.subtype()) {
                case "REJECT" -> 9;
                case "APPROVE" -> 4;
                default -> 6.5;
            };
            case CORRECTION -> 8;
            case VERIFICATION -> 7;
            case REQUEST -> (turn.has(TurnSignal.FIRST_IN_SESSION) ? 7 : 5) + ("DECOMPOSED".equals(primary.subtype()) ? 1 : 0);
        };
        double score = base * (0.6 + 0.4 * primary.confidence());
        if (outcome.fixedTests()) {
            score += 1.5;
        } else if (outcome.testAfter() != null) {
            score += 0.5;
        }
        if (!outcome.diff().isEmpty()) {
            score += 0.5;
        }
        if (turn.labels().stream().map(TurnLabel::type).distinct().count() >= 2) {
            score += 0.5;
        }
        return Math.round(score * 100) / 100.0;
    }

    private static Map<String, Object> label(TurnLabel label) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", label.type().name());
        json.put("typeLabel", label.type().label());
        json.put("subtype", label.subtype());
        json.put("subtypeLabel", JudgmentLabels.subtype(label.type(), label.subtype()));
        json.put("phrase", label.matchedPhrase());
        json.put("confidence", label.confidence());
        return json;
    }

    /** 사용자가 본 AI 출력 하나 */
    private static Map<String, Object> saw(TimelineEvent event) {
        Map<String, Object> attrs = event.detail() instanceof EventDetail.Session s ? s.attributes() : Map.of();
        String kind;
        String text;
        if (event.type() == EventType.TOOL_RESULT && Boolean.TRUE.equals(attrs.get("rejected"))) {
            kind = "REJECTED_TOOL";
            text = String.valueOf(attrs.getOrDefault("rejectionReason", ""));
        } else if (event.type() == EventType.TOOL_RESULT) {
            kind = "FAILURE";
            text = String.valueOf(attrs.getOrDefault("output", ""));
        } else if (event.type() == EventType.TOOL_CALL) {
            kind = "PROPOSAL";
            text = String.valueOf(attrs.getOrDefault("input", ""));
        } else {
            kind = "AI_MESSAGE";
            text = String.valueOf(attrs.getOrDefault("text", event.summary()));
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("kind", kind);
        json.put("summary", event.summary());
        json.put("text", cut(text.strip(), SAW_TEXT_MAX));
        return json;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
