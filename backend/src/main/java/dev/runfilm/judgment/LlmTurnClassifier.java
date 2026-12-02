package dev.runfilm.judgment;

import java.util.List;

import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * LLM으로 턴 분류를 다시 판정하는 확장 지점. 구현은 없다.
 *
 * <p>붙이려면 이 인터페이스를 구현한 Spring 빈을 하나 등록하고 {@code runfilm.judgment.llm-classification=true}로 켠다.
 *
 * <ul>
 *   <li>규칙 분류가 끝난 뒤 턴마다 호출된다. 규칙 결과를 참고로 받는다.</li>
 *   <li>예외를 던지거나 null을 돌려주면 규칙 결과를 그대로 쓴다. 실패해도 필름 생성은 멈추지 않는다.</li>
 *   <li>{@code timeline}은 비밀값 마스킹이 끝난 것이다. 외부 API로 보낼 때도 이 범위를 넘지 않는다.</li>
 * </ul>
 */
public interface LlmTurnClassifier {

    /** @return 새 분류. 바꾸지 않으려면 null. */
    TurnClassifier.Result reclassify(UserTurn turn, TurnClassifier.Result ruleResult, List<TimelineEvent> timeline);
}
