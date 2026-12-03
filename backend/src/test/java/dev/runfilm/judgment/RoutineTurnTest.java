package dev.runfilm.judgment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RoutineTurnTest {

    static UserTurn turn(String text) {
        UserTurn turn = new UserTurn(1, "s", 0, Instant.EPOCH, UserTurn.Kind.PROMPT, text, "", Set.of(), List.of(),
                List.of(), List.of(), false);
        return turn.withLabels(new RuleBasedTurnClassifier().classify(turn, List.of()).labels(), false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"커밋·푸시", "커밋하고 푸시", "푸시해줘", "커밋·푸시하고 배포", "commit and push"})
    void 커밋과_푸시만_시킨_말은_판단으로_보지_않는다(String text) {
        assertThat(JudgmentHighlights.isRoutine(turn(text))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"깃모지를 사용해 기능별로 나눠서 커밋해", "배포를 할까 그냥?", "커밋하지 말고 되돌려", "푸시 알림 기능을 만들어"})
    void 다른_요구가_붙으면_남긴다(String text) {
        assertThat(JudgmentHighlights.isRoutine(turn(text))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"용의 크기가 너무 커보여 더 작게 해", "흰 틈도 지워줘", "버튼이 겹쳐"})
    void 결과물의_모양을_지적하면_수정_요청이다(String text) {
        assertThat(turn(text).hasType(TurnType.CORRECTION)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"테스트 데이터 삭제", "깃 이그노어 만들어줘", "README 만들어줘"})
    void 평범한_요청은_수정_요청이_아니다(String text) {
        assertThat(turn(text).hasType(TurnType.CORRECTION)).isFalse();
    }
}
