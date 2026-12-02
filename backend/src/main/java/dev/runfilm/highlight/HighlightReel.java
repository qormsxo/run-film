package dev.runfilm.highlight;

import java.util.List;
import java.util.Map;

import dev.runfilm.judgment.JudgmentSummary;
import dev.runfilm.judgment.TurnOutcome;
import dev.runfilm.judgment.UserTurn;

/**
 * 2분 분량으로 고른 하이라이트 묶음과 판단 요약.
 *
 * @param highlights     시간순. 각 항목의 offsetSeconds가 필름 안 시작 시점이다.
 * @param totalSeconds   전체 길이
 * @param candidateCount 고르기 전 후보 수
 * @param narrated       LLM 등 외부 narrator가 제목·설명을 다시 썼으면 true
 * @param summary        판단 요약 지표
 * @param turns          분류된 사용자 턴 전체 ("전체 흐름" 목록용)
 * @param outcomes       턴 번호 → 그 턴 뒤에 바뀐 것
 */
public record HighlightReel(List<Highlight> highlights, int totalSeconds, int candidateCount, boolean narrated,
                            JudgmentSummary summary, List<UserTurn> turns, Map<Integer, TurnOutcome> outcomes) {

    public HighlightReel {
        highlights = List.copyOf(highlights);
        turns = List.copyOf(turns);
        outcomes = Map.copyOf(outcomes);
    }
}
