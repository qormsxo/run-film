package dev.runfilm.judgment;

import java.util.ArrayList;
import java.util.List;

import dev.runfilm.ingest.timeline.TimelineEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 타임라인 → 분류된 사용자 턴 목록 */
@Service
public class TurnAnalyzer {

    private static final Logger log = LoggerFactory.getLogger(TurnAnalyzer.class);

    private final TurnSegmenter segmenter;
    private final TurnClassifier ruleClassifier;
    private final LlmTurnClassifier llmClassifier;

    @Autowired
    public TurnAnalyzer(TurnSegmenter segmenter, RuleBasedTurnClassifier ruleClassifier,
                        ObjectProvider<LlmTurnClassifier> llmClassifier, JudgmentProperties properties) {
        this.segmenter = segmenter;
        this.ruleClassifier = ruleClassifier;
        this.llmClassifier = properties.llmClassification() ? llmClassifier.getIfAvailable() : null;
    }

    /** 규칙 분류만 쓰는 인스턴스 (테스트용) */
    public static TurnAnalyzer ruleBased() {
        return new TurnAnalyzer(new TurnSegmenter(), new RuleBasedTurnClassifier(), null);
    }

    private TurnAnalyzer(TurnSegmenter segmenter, TurnClassifier ruleClassifier, LlmTurnClassifier llmClassifier) {
        this.segmenter = segmenter;
        this.ruleClassifier = ruleClassifier;
        this.llmClassifier = llmClassifier;
    }

    public List<UserTurn> analyze(List<TimelineEvent> timeline) {
        List<UserTurn> turns = segmenter.segment(timeline);
        List<UserTurn> classified = new ArrayList<>(turns.size());
        for (UserTurn turn : turns) {
            TurnClassifier.Result result = ruleClassifier.classify(turn, timeline);
            if (llmClassifier != null) {
                try {
                    TurnClassifier.Result llm = llmClassifier.reclassify(turn, result, timeline);
                    if (llm != null) {
                        result = llm;
                    }
                } catch (RuntimeException e) {
                    log.warn("LLM 턴 분류 실패, 규칙 결과를 씁니다 (턴 {})", turn.index(), e);
                }
            }
            classified.add(turn.withLabels(result.labels(), result.approval()));
        }
        return classified;
    }
}
