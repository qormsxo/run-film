package dev.runfilm.judgment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * 규칙 기반 턴 분류. 한국어와 영어 표현을 본다.
 *
 * <p>순서:
 * <ol>
 *   <li>구조 신호: AI 질문에 답함, 계획 승인·반려, 도구 실행 거부. 확신도가 가장 높다.</li>
 *   <li>사용자가 직접 쓴 글의 표현: 방향 전환, 거절·선택, 수정 요청, 검증 요청.</li>
 *   <li>작업을 멈춘 직후의 메시지: 글에서 수정·방향 전환이 읽히면 그 유형(멈췄다는 표시를 붙여서),
 *       되묻는 질문이거나 아무것도 안 읽히면 "거절과 결정".</li>
 *   <li>붙여 넣은 글: 방향 전환만 본다. 붙여 넣은 명세에는 "버그, 성능" 같은 단어가 목록으로 들어 있는 일이 많아서다.</li>
 *   <li>아무것도 안 걸리면 요청. 세션의 첫 메시지는 항상 요청이 붙고, 고칠 결과가 아직 없으므로 수정 요청은 붙지 않는다.</li>
 * </ol>
 *
 * <p>"말고", "빼고" 같은 표현은 직전에 AI가 제안·질문했을 때만 "거절"로 본다. 그 밖에는 요청의 조건일 때가 많다.
 * 제안이 없던 자리에서는 "하지 마", "빼 줘"처럼 명령형일 때만 수정 요청으로 본다.
 */
@Component
public class RuleBasedTurnClassifier implements TurnClassifier {

    static final double STRUCTURAL = 0.95;
    static final double INTERRUPTED = 0.9;
    static final double LEADING_MARKER = 0.8;
    static final double KEYWORD = 0.65;
    static final double PASTED_FACTOR = 0.6;
    private static final int PHRASE_MAX = 40;
    private static final int APPROVAL_TAIL_MAX = 30;

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern APPROVAL = Pattern.compile(
            "^\\s*(?:응+|어+|ㅇㅇ|ㅇㅋ|넵|네+|예|yes|yep|yeah|ok(?:ay)?|오케이|좋아요?|그래|그렇게 ?해(?: ?줘)?"
                    + "|진행(?:해(?: ?줘)?)?|고고|ㄱㄱ|go(?: ahead)?|sure|please do|do it|해 ?줘)(?=[\\s,.!~]|$)[\\s,.!~]*(.*)$", FLAGS);

    private static final Pattern DIRECTION = Pattern.compile(
            "방향(?:을|이)? ?(?:바꾸|바꿔|전환|틀)|기존\\s*[:：][\\s\\S]{0,600}?변경\\s*[:：]|처음부터 ?다시|그게 아니라"
                    + "|(?:의도|요구 ?사항|목표|컨셉|범위|접근 ?방식)(?:을|를|이|가)? ?(?:바꾸|바꿔|바뀌|변경)"
                    + "|pivot|change (?:of )?(?:plan|direction)|scratch that|start over", FLAGS);

    private static final Pattern CHOOSE = Pattern.compile(
            "\\S+(?:으로|로|대로) ?(?:진행|가자|가요|하자|할게|갈게|할래|해 ?줘)(?=[\\s.!~]|$)"
                    + "|(?:\\d+|첫|두|세|네) ?번(?:째)? ?(?:으로|로|안|이 좋|이요|요)"
                    + "|(?:option|plan) [a-z0-9]\\b|go with \\S+", FLAGS);

    /** AI가 제안·질문한 직후에만 거절로 보는 표현 */
    private static final Pattern REJECT = Pattern.compile(
            "하지 ?마|하지 ?말고|쓰지 ?마|쓰지 ?말고|말고|필요 ?없|빼(?:고|자|줘|라)|안 ?할래|안 ?해도 ?돼|그만|멈춰|되돌려|롤백"
                    + "|revert|don'?t|do not|no need|not needed|instead", FLAGS);

    /** 제안이 없던 자리에서도 수정 요청으로 보는 명령형 거절 */
    private static final Pattern REJECT_IMPERATIVE = Pattern.compile(
            "하지 ?마(?!다)|쓰지 ?마|하지 ?말라|빼(?:줘|라)|그만(?:해|둬)|되돌려|롤백|revert", FLAGS);

    private static final Pattern CORRECTION_LEADING = Pattern.compile(
            "^\\s*(?:아니|아냐|ㄴㄴ|노노|no[,.! ]|wait)", FLAGS);

    private static final Pattern CORRECTION = Pattern.compile(
            "다시 ?(?:해|만들|작성|짜|봐)|고쳐|수정해|틀렸|틀린|잘못|안 ?(?:돼|되|됨|나와|나옴|보여|보임|떠|맞)"
                    + "|이상해|이상하|깨져"
                    // 결과물의 모양·정도를 지적하는 말: "너무 커 보여", "더 작게 해", "흰 틈도 지워줘"
                    + "|너무 .{0,6}?(?:커|크|작|길|짧|많|적|넓|좁|밝|어두|어둡|복잡|어려)"
                    + "|(?:더|좀) (?:작게|크게|짧게|길게|넓게|좁게|밝게|어둡게|간단하게|쉽게)"
                    + "|(?:틈|여백|잔상|얼룩)(?:을|를|이|가|도)? ?(?:지워|없애|보여|생겨|남)|잘려|겹쳐|삐져|깨짐|왜 .{0,30}?(?:안|못|이렇|그렇|저렇)|(?:^|\\s)별로(?:야|다|인데|네|임|\\s|$)|마음에 안"
                    + "|\\bfix\\b|wrong|broken|doesn'?t work|not working|incorrect", FLAGS);

    /** 수정 요청 세부 유형. 위에서부터 먼저 걸린 것 */
    private static final Map<String, Pattern> CORRECTION_KINDS = new LinkedHashMap<>();

    static {
        CORRECTION_KINDS.put("SECURITY", Pattern.compile(
                "보안|토큰|비밀 ?(?:값|번호)?|api ?키|마스킹|권한|인증|인젝션|xss|csrf|secret|개인 ?정보|노출", FLAGS));
        CORRECTION_KINDS.put("PERFORMANCE", Pattern.compile(
                "느려|느림|느리|성능|메모리|쿼리|n\\+1|캐시|timeout|타임아웃|latency|slow|오래 걸", FLAGS));
        CORRECTION_KINDS.put("BUG", Pattern.compile(
                "에러|오류|버그|안 ?(?:돼|되|됨)|깨져|깨짐|실패|exception|error|crash|npe|500|bug", FLAGS));
        CORRECTION_KINDS.put("DESIGN", Pattern.compile(
                "구조|설계|분리|책임|레이어|인터페이스|의존|중복|추상화|패키지|모듈|아키텍처|refactor|coupling", FLAGS));
        CORRECTION_KINDS.put("UX", Pattern.compile(
                "버튼|화면|입력 ?창|크기|사진|이미지|그림|여백|틈|페이지|레이아웃|디자인|색깔|색상|\\bui\\b|\\bux\\b|클릭|링크", FLAGS));
        CORRECTION_KINDS.put("NAMING", Pattern.compile(
                "이름|네이밍|용어|(?:라는|이라는|란) ?말|말투|표현|한글로|영어로|한국어로|문구|단어|rename|wording", FLAGS));
    }

    /** 검증 요청 세부 유형 */
    private static final Map<String, Pattern> VERIFICATION_KINDS = new LinkedHashMap<>();

    static {
        VERIFICATION_KINDS.put("EDGE_CASE", Pattern.compile(
                "엣지 ?케이스|경계 ?(?:값|조건)|예외 ?(?:케이스|상황)|edge ?case|corner ?case|null일 ?때|빈 값일|동시성", FLAGS));
        VERIFICATION_KINDS.put("TEST", Pattern.compile(
                "테스트(?:를|도|가|코드)? ?(?:추가|작성|짜|만들|돌려|실행|붙여|넣어|같이)|테스트도"
                        + "|add (?:a )?tests?|write (?:a )?tests?|unit tests?|커버리지|coverage", FLAGS));
        VERIFICATION_KINDS.put("RUN", Pattern.compile(
                "(?:돌려|실행해|띄워|재현해|검증해|확인해) ?(?:봐|보고|줘|본)|실제 (?:로그|데이터|환경)(?:로|에서)"
                        + "|(?:검증|재현|증명)(?:해|하고|해서|돼|되는지)|(?:테스트|확인|검증)(?:한|해 ?본) ?(?:거|것) ?맞"
                        + "|확인(?:해야|하고 ?알려)|verify|make sure|double.check", FLAGS));
    }

    private static final Pattern LIST_ITEM = Pattern.compile("(?m)^\\s*(?:[-*•]|\\d+[.)])\\s+\\S");
    private static final Pattern QUESTION = Pattern.compile(
            "(?:\\?|？|(?:야|니|나|까|냐|지|거야|건가|는데)\\?*)\\s*$");

    @Override
    public Result classify(UserTurn turn, List<TimelineEvent> timeline) {
        List<TurnLabel> labels = new ArrayList<>();
        structural(turn, labels);

        String own = turn.text().strip();
        String pasted = turn.pastedText().strip();
        boolean first = turn.has(TurnSignal.FIRST_IN_SESSION);
        boolean interrupted = turn.has(TurnSignal.INTERRUPTED_BEFORE);
        boolean afterProposal = turn.has(TurnSignal.AFTER_PROPOSAL) || turn.has(TurnSignal.TOOL_REJECTED);

        List<TurnLabel> textLabels = new ArrayList<>();
        keywords(own, afterProposal, first, textLabels);

        if (turn.kind() == UserTurn.Kind.PROMPT && labels.isEmpty() && textLabels.isEmpty() && pasted.isEmpty()
                && !interrupted) {
            Matcher approval = APPROVAL.matcher(own);
            if (approval.matches() && approval.group(1).strip().length() <= APPROVAL_TAIL_MAX) {
                labels.add(new TurnLabel(TurnType.DECISION, "APPROVE", phrase(own), afterProposal ? 0.85 : 0.6));
                return new Result(labels, true);
            }
        }

        if (interrupted) {
            interruption(own, textLabels);
        }
        labels.addAll(textLabels);
        if (!pasted.isEmpty()) {
            find(DIRECTION, pasted).ifPresent(p -> labels.add(new TurnLabel(TurnType.DIRECTION_CHANGE, null,
                    "붙여 넣은 글: " + p, LEADING_MARKER * PASTED_FACTOR)));
        }

        if (turn.kind() == UserTurn.Kind.PROMPT && (labels.isEmpty() || first)) {
            labels.add(request(own.isEmpty() ? pasted : own, first));
        }
        if (labels.isEmpty()) {
            labels.add(new TurnLabel(TurnType.DECISION, "CHOOSE", phrase(own), 0.5));
        }
        return new Result(dedupe(labels), false);
    }

    private static void structural(UserTurn turn, List<TurnLabel> labels) {
        if (turn.has(TurnSignal.PLAN_APPROVED)) {
            labels.add(new TurnLabel(TurnType.DECISION, "APPROVE", "계획 승인", STRUCTURAL));
        }
        if (turn.has(TurnSignal.PLAN_REJECTED)) {
            labels.add(new TurnLabel(TurnType.DECISION, "REJECT", "계획 반려", STRUCTURAL));
        }
        if (turn.has(TurnSignal.ANSWERED_QUESTION)) {
            labels.add(new TurnLabel(TurnType.DECISION, "CHOOSE", "AI 질문에 답함: " + phrase(turn.text()), STRUCTURAL));
        }
        if (turn.has(TurnSignal.QUESTION_DECLINED)) {
            labels.add(new TurnLabel(TurnType.DECISION, "REJECT", "AI 질문의 선택지를 거부함", STRUCTURAL));
        }
        if (turn.has(TurnSignal.TOOL_REJECTED)) {
            labels.add(new TurnLabel(TurnType.DECISION, "REJECT", "AI의 도구 실행을 거부함", INTERRUPTED));
        }
    }

    /**
     * 작업을 멈추고 한 말. 되묻는 질문이면 AI의 방향에 이의를 단 것으로 보고 "거절과 결정",
     * 수정·방향 전환이 읽히면 그 유형에 멈췄다는 표시와 높은 확신도를 준다. 검증 요청이면 그대로 둔다.
     * 아무것도 안 읽히면 "거절과 결정".
     */
    private static void interruption(String own, List<TurnLabel> textLabels) {
        boolean question = !own.isEmpty() && QUESTION.matcher(own).find();
        if (question || textLabels.stream().noneMatch(l -> l.type() == TurnType.CORRECTION
                || l.type() == TurnType.DIRECTION_CHANGE || l.type() == TurnType.DECISION
                || l.type() == TurnType.VERIFICATION)) {
            textLabels.add(new TurnLabel(TurnType.DECISION, "REJECT",
                    question ? "AI 작업을 멈추고 되물음" : "AI 작업을 중단함", INTERRUPTED));
            return;
        }
        textLabels.replaceAll(l -> l.type() == TurnType.CORRECTION || l.type() == TurnType.DIRECTION_CHANGE
                ? new TurnLabel(l.type(), l.subtype(), "작업을 멈추고 · " + l.matchedPhrase(), Math.max(l.confidence(), INTERRUPTED))
                : l);
    }

    private static void keywords(String text, boolean afterProposal, boolean first, List<TurnLabel> labels) {
        if (text.isEmpty()) {
            return;
        }
        find(DIRECTION, text).ifPresent(p ->
                labels.add(new TurnLabel(TurnType.DIRECTION_CHANGE, null, p, LEADING_MARKER)));

        find(CHOOSE, text).ifPresent(p ->
                labels.add(new TurnLabel(TurnType.DECISION, "CHOOSE", p, afterProposal ? 0.85 : KEYWORD)));
        if (afterProposal) {
            find(REJECT, text).ifPresent(p -> labels.add(new TurnLabel(TurnType.DECISION, "REJECT", p, 0.85)));
        }

        if (!first) {
            String leading = find(CORRECTION_LEADING, text).orElse(null);
            String marker = find(CORRECTION, text)
                    .or(() -> afterProposal ? Optional.empty() : find(REJECT_IMPERATIVE, text))
                    .orElse(null);
            String phrase = leading != null ? leading : marker;
            if (phrase != null) {
                double confidence = leading != null ? LEADING_MARKER : KEYWORD;
                List<String> kinds = new ArrayList<>();
                for (Map.Entry<String, Pattern> kind : CORRECTION_KINDS.entrySet()) {
                    if (kind.getValue().matcher(text).find()) {
                        kinds.add(kind.getKey());
                    }
                }
                if (kinds.isEmpty()) {
                    kinds.add("OTHER");
                }
                for (String kind : kinds) {
                    labels.add(new TurnLabel(TurnType.CORRECTION, kind, phrase.strip(), confidence));
                }
            }
        }

        for (Map.Entry<String, Pattern> kind : VERIFICATION_KINDS.entrySet()) {
            find(kind.getValue(), text).ifPresent(p ->
                    labels.add(new TurnLabel(TurnType.VERIFICATION, kind.getKey(), p, KEYWORD)));
        }
    }

    private static TurnLabel request(String text, boolean first) {
        Matcher items = LIST_ITEM.matcher(text);
        int count = 0;
        while (items.find()) {
            count++;
        }
        double confidence = first ? 0.9 : 0.5;
        if (count >= 3) {
            return new TurnLabel(TurnType.REQUEST, "DECOMPOSED", "항목 " + count + "개로 나눠 요청", confidence);
        }
        if (text.length() <= 200 && QUESTION.matcher(text).find()) {
            return new TurnLabel(TurnType.REQUEST, "QUESTION", phrase(text), confidence);
        }
        return new TurnLabel(TurnType.REQUEST, null, phrase(text), confidence);
    }

    private static Optional<String> find(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? Optional.of(phrase(m.group())) : Optional.empty();
    }

    private static String phrase(String text) {
        String oneLine = text.strip().replaceAll("\\s+", " ");
        return oneLine.length() <= PHRASE_MAX ? oneLine : oneLine.substring(0, PHRASE_MAX - 1) + "…";
    }

    /** 같은 유형·세부 유형이 여러 번 걸리면 확신도가 높은 것 하나만 */
    private static List<TurnLabel> dedupe(List<TurnLabel> labels) {
        Map<String, TurnLabel> best = new LinkedHashMap<>();
        for (TurnLabel label : labels) {
            best.merge(label.type() + "/" + label.subtype(), label,
                    (a, b) -> b.confidence() > a.confidence() ? b : a);
        }
        return List.copyOf(best.values());
    }
}
