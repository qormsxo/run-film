package dev.runfilm.judgment;

import java.util.List;

import dev.runfilm.ingest.timeline.TimelineEvent;

/** 사용자 턴에 유형을 붙인다. 기본 구현은 {@link RuleBasedTurnClassifier}. */
public interface TurnClassifier {

    /**
     * @param turn     분류할 턴 (labels는 비어 있음)
     * @param timeline 턴의 인덱스가 가리키는 타임라인 (마스킹이 끝난 것)
     * @return 붙일 분류. 비어 있으면 안 된다. 동의만 한 메시지면 {@link Result#approval()}을 true로.
     */
    Result classify(UserTurn turn, List<TimelineEvent> timeline);

    record Result(List<TurnLabel> labels, boolean approval) {
        public Result {
            if (labels.isEmpty()) {
                throw new IllegalArgumentException("분류가 하나 이상 있어야 합니다");
            }
            labels = List.copyOf(labels);
        }
    }
}
