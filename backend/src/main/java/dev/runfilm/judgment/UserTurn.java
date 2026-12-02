package dev.runfilm.judgment;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 사용자 턴: 사용자 메시지(또는 AI 질문에 대한 답) 하나와 그 앞뒤 맥락.
 *
 * <p>"본 것 → 요구한 것 → 바뀐 것"의 재료다.
 *
 * @param index         필름 안 순번 (0부터)
 * @param promptIndex   사용자 메시지·답 이벤트의 타임라인 인덱스
 * @param kind          메시지인지, AI 질문에 대한 답인지
 * @param text          사용자가 직접 쓴 글 (답이면 고른 답이나 반려 이유)
 * @param pastedText    붙여 넣은 글. 없으면 빈 문자열.
 * @param sawIndexes    사용자가 이 메시지 직전에 본 AI 출력: 마지막 응답, 실패한 명령, 제안·질문, 거부한 도구 (타임라인 순)
 * @param resultIndexes 다음 턴 전까지 AI가 한 일과 그 사이의 커밋 (타임라인 순)
 * @param labels        분류 결과. 분류 전에는 빈 목록.
 * @param approval      "응", "Yes, set up git"처럼 직전 제안에 동의만 한 메시지. 요청 수와 하이라이트에서 뺀다.
 */
public record UserTurn(
        int index,
        String sessionId,
        int promptIndex,
        Instant occurredAt,
        Kind kind,
        String text,
        String pastedText,
        Set<TurnSignal> signals,
        List<Integer> sawIndexes,
        List<Integer> resultIndexes,
        List<TurnLabel> labels,
        boolean approval) {

    public enum Kind {
        PROMPT, ANSWER
    }

    public UserTurn {
        text = text == null ? "" : text;
        pastedText = pastedText == null ? "" : pastedText;
        signals = Set.copyOf(signals);
        sawIndexes = List.copyOf(sawIndexes);
        resultIndexes = List.copyOf(resultIndexes);
        labels = List.copyOf(labels);
    }

    public UserTurn withLabels(List<TurnLabel> newLabels, boolean newApproval) {
        return new UserTurn(index, sessionId, promptIndex, occurredAt, kind, text, pastedText, signals, sawIndexes,
                resultIndexes, newLabels, newApproval);
    }

    public boolean has(TurnSignal signal) {
        return signals.contains(signal);
    }

    /** 대표 유형. 분류 전이면 null. */
    public TurnLabel primary() {
        return labels.isEmpty() ? null : TurnLabel.primaryOf(labels);
    }

    public boolean hasType(TurnType type) {
        return labels.stream().anyMatch(l -> l.type() == type);
    }

    public boolean hasLabel(TurnType type, String subtype) {
        return labels.stream().anyMatch(l -> l.type() == type && subtype.equals(l.subtype()));
    }
}
