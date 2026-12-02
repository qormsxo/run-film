package dev.runfilm.judgment;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.EventSource;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * 병합된 타임라인을 사용자 턴으로 나눈다. 분류는 하지 않는다 ({@link TurnClassifier}의 일).
 *
 * <ul>
 *   <li>턴은 사용자 메시지(USER_PROMPT, 중단 표시 제외) 또는 AI 질문에 대한 답(USER_ANSWER)에서 시작한다.</li>
 *   <li>세션이 여러 개면 세션마다 따로 나눈다. 서브에이전트(sidechain) 이벤트는 턴을 시작하지 않는다.</li>
 *   <li>커밋은 커밋 시각 직전에 시작한 턴(세션과 무관)의 결과에 붙인다.</li>
 *   <li>중단·도구 거부·실패는 다음 턴의 신호가 된다.</li>
 * </ul>
 */
@Component
public class TurnSegmenter {

    private static final int MAX_SAW = 3;

    /** AI 응답이 사용자에게 묻거나 제안하며 끝났는가 */
    private static final Pattern PROPOSAL = Pattern.compile(
            "(?:\\?|？|할까요|할까|드릴까요|볼까요|어떨까요|어떠세요|괜찮을까요|진행할까요|원하시면|원하세요"
                    + "|want me to|should i|shall i|would you like|do you want|let me know)[\\s.!)*`]*$",
            Pattern.CASE_INSENSITIVE);

    /** 작업 지시가 아니라 앱을 조작하는 명령. 턴으로 치지 않는다. */
    private static final Set<String> APP_COMMANDS = Set.of(
            "/compact", "/clear", "/model", "/config", "/cost", "/help", "/resume", "/login", "/logout", "/status",
            "/permissions", "/fast", "/effort", "/mcp", "/memory", "/exit", "/quit", "/doctor", "/theme", "/vim",
            "/terminal-setup", "/ide", "/hooks", "/agents", "/context", "/usage", "/statusline", "/plugin", "/rewind",
            "/export", "/output-style", "/add-dir", "/upgrade", "/release-notes", "/privacy-settings", "/bug");

    public List<UserTurn> segment(List<TimelineEvent> timeline) {
        Map<String, SessionState> sessions = new HashMap<>();
        List<Builder> turns = new ArrayList<>();

        for (int i = 0; i < timeline.size(); i++) {
            TimelineEvent event = timeline.get(i);
            if (event.source() == EventSource.GIT) {
                Builder owner = latestStartedBefore(turns, event);
                if (owner != null) {
                    owner.results.add(i);
                }
                continue;
            }
            Map<String, Object> attrs = attributes(event);
            if (Boolean.TRUE.equals(attrs.get("sidechain"))) {
                Builder current = sessions.computeIfAbsent(event.sessionId(), k -> new SessionState()).current;
                if (current != null) {
                    current.results.add(i);
                }
                continue;
            }
            SessionState state = sessions.computeIfAbsent(event.sessionId(), k -> new SessionState());

            boolean interruption = event.type() == EventType.USER_PROMPT && Boolean.TRUE.equals(attrs.get("interrupted"));
            if (event.type() == EventType.USER_PROMPT && !interruption && isNoise(attrs)) {
                continue;
            }
            boolean starts = (event.type() == EventType.USER_PROMPT && !interruption) || event.type() == EventType.USER_ANSWER;
            if (!starts) {
                observe(event, i, attrs, state);
                if (state.current != null) {
                    state.current.results.add(i);
                }
                continue;
            }

            Builder turn = new Builder(turns.size(), event, i);
            turn.signals.addAll(state.pendingSignals);
            if (state.current == null) {
                turn.signals.add(TurnSignal.FIRST_IN_SESSION);
            }
            if (state.lastFailure != null) {
                turn.signals.add(TurnSignal.AFTER_FAILURE);
            }
            if (state.lastProposal != null || (state.lastAssistant != null
                    && PROPOSAL.matcher(stripTrailing(timeline.get(state.lastAssistant))).find())) {
                turn.signals.add(TurnSignal.AFTER_PROPOSAL);
            }
            Set<Integer> saw = new TreeSet<>();
            for (Integer candidate : new Integer[] {state.lastRejected, state.lastProposal, state.lastFailure, state.lastAssistant}) {
                if (candidate != null && saw.size() < MAX_SAW) {
                    saw.add(candidate);
                }
            }
            turn.saw.addAll(saw);
            if (event.type() == EventType.USER_ANSWER) {
                fillAnswer(turn, attrs);
            } else {
                Object own = attrs.get("ownText");
                turn.text = own instanceof String s ? s : event.summary();
                Object text = attrs.get("text");
                if (!(own instanceof String) && text instanceof String s) {
                    turn.text = s;
                }
                turn.pasted = attrs.get("pastedText") instanceof String s ? s : "";
            }
            turns.add(turn);
            state.reset(turn);
        }

        List<UserTurn> result = new ArrayList<>(turns.size());
        for (Builder b : turns) {
            result.add(b.build());
        }
        return result;
    }

    /** 앱 조작 명령이거나 글이 없는 메시지 (이미지만 보낸 경우 등) */
    private static boolean isNoise(Map<String, Object> attrs) {
        if (attrs.get("command") instanceof String command && APP_COMMANDS.contains(command.strip())) {
            return true;
        }
        Object text = attrs.get("text");
        return !(text instanceof String s) || s.isBlank();
    }

    private static void observe(TimelineEvent event, int index, Map<String, Object> attrs, SessionState state) {
        switch (event.type()) {
            case USER_PROMPT -> state.pendingSignals.add(TurnSignal.INTERRUPTED_BEFORE); // 중단 표시
            case ASSISTANT_MESSAGE -> state.lastAssistant = index;
            case TOOL_CALL -> {
                String summary = event.summary();
                if (summary.startsWith("질문 ·") || summary.startsWith("계획 제안 ·")) {
                    state.lastProposal = index;
                }
            }
            case TOOL_RESULT -> {
                if (Boolean.TRUE.equals(attrs.get("rejected"))) {
                    state.pendingSignals.add(TurnSignal.TOOL_REJECTED);
                    state.lastRejected = index;
                } else if (Boolean.TRUE.equals(attrs.get("isError"))
                        || (attrs.get("exitCode") instanceof Integer code && code != 0)) {
                    state.lastFailure = index;
                } else if (attrs.get("exitCode") instanceof Integer code && code == 0) {
                    state.lastFailure = null; // 실패 뒤 다시 성공했으면 실패를 본 것으로 치지 않는다
                }
            }
            default -> {
                // 파일 변경·명령 실행은 결과로만 쓴다
            }
        }
    }

    private static void fillAnswer(Builder turn, Map<String, Object> attrs) {
        turn.kind = UserTurn.Kind.ANSWER;
        String kind = String.valueOf(attrs.get("answerKind"));
        String reason = attrs.get("reason") instanceof String s ? s : "";
        if ("PLAN".equals(kind)) {
            boolean approved = Boolean.TRUE.equals(attrs.get("approved"));
            turn.signals.add(approved ? TurnSignal.PLAN_APPROVED : TurnSignal.PLAN_REJECTED);
            turn.text = approved ? "계획 승인" : reason.isEmpty() ? "계획 반려" : reason;
        } else if (Boolean.TRUE.equals(attrs.get("declined"))) {
            turn.signals.add(TurnSignal.QUESTION_DECLINED);
            turn.text = reason.isEmpty() ? "질문에 답하지 않음" : reason;
        } else {
            turn.signals.add(TurnSignal.ANSWERED_QUESTION);
            turn.text = attrs.get("answer") instanceof String s ? s : "";
        }
    }

    /** 커밋 시각 직전에 시작한 턴. 같은 시각이면 앞 턴. */
    private static Builder latestStartedBefore(List<Builder> turns, TimelineEvent commit) {
        Builder found = null;
        for (Builder turn : turns) {
            if (!turn.at.isAfter(commit.occurredAt())) {
                found = turn;
            }
        }
        return found;
    }

    private static String stripTrailing(TimelineEvent event) {
        Object text = attributes(event).get("text");
        String s = text instanceof String t ? t : event.summary();
        return s.strip();
    }

    private static Map<String, Object> attributes(TimelineEvent event) {
        return event.detail() instanceof EventDetail.Session session ? session.attributes() : Map.of();
    }

    private static final class SessionState {
        final Set<TurnSignal> pendingSignals = EnumSet.noneOf(TurnSignal.class);
        Builder current;
        Integer lastAssistant;
        Integer lastFailure;
        Integer lastProposal;
        Integer lastRejected;

        void reset(Builder turn) {
            current = turn;
            pendingSignals.clear();
            lastAssistant = null;
            lastFailure = null;
            lastProposal = null;
            lastRejected = null;
        }
    }

    private static final class Builder {
        final int index;
        final String sessionId;
        final int promptIndex;
        final java.time.Instant at;
        final Set<TurnSignal> signals = EnumSet.noneOf(TurnSignal.class);
        final List<Integer> saw = new ArrayList<>();
        final List<Integer> results = new ArrayList<>();
        UserTurn.Kind kind = UserTurn.Kind.PROMPT;
        String text = "";
        String pasted = "";

        Builder(int index, TimelineEvent event, int promptIndex) {
            this.index = index;
            this.sessionId = event.sessionId();
            this.promptIndex = promptIndex;
            this.at = event.occurredAt();
        }

        UserTurn build() {
            return new UserTurn(index, sessionId, promptIndex, at, kind, text, pasted, signals, saw, results,
                    List.of(), false);
        }
    }
}
