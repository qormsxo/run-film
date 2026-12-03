package dev.runfilm.judgment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class RuleBasedTurnClassifierTest {

    final TurnAnalyzer analyzer = TurnAnalyzer.ruleBased();

    /** 첫 메시지 하나 뒤에 붙은 두 번째 메시지를 분류한다 (첫 메시지 신호를 피하려고) */
    UserTurn second(Timeline timeline) {
        List<TimelineEvent> events = timeline.build();
        return analyzer.analyze(events).getLast();
    }

    UserTurn afterWork(String text) {
        return second(new Timeline().prompt("시작").assistant("만들었습니다.").prompt(text));
    }

    UserTurn afterProposal(String text) {
        return second(new Timeline().prompt("시작").assistant("A안과 B안이 있습니다. 어느 쪽으로 할까요?").prompt(text));
    }

    @Nested
    class 요청 {

        @Test
        void 첫_메시지는_요청이고_항목_수를_센다() {
            UserTurn turn = analyzer.analyze(new Timeline().prompt("""
                    런 필름 기획을 정리해 줘
                    - MVP 범위
                    - 기술 스택
                    - 데이터 모델
                    """).build()).getFirst();

            assertThat(turn.primary().type()).isEqualTo(TurnType.REQUEST);
            assertThat(turn.primary().subtype()).isEqualTo("DECOMPOSED");
            assertThat(turn.primary().matchedPhrase()).isEqualTo("항목 3개로 나눠 요청");
        }

        @Test
        void 아무_표현도_안_걸리면_요청() {
            UserTurn turn = afterWork("업로드 API도 만들어 줘");

            assertThat(turn.labels()).extracting(TurnLabel::type).containsExactly(TurnType.REQUEST);
        }

        @Test
        void 질문은_요청의_세부_유형() {
            assertThat(afterWork("이거 실행을 어떻게 해?").primary().subtype()).isEqualTo("QUESTION");
        }

        @Test
        void 첫_요청에_테스트를_같이_요구하면_검증_요청도_붙는다() {
            UserTurn turn = analyzer.analyze(new Timeline().prompt("git 모듈을 만들어 줘. 테스트도 같이 작성해 줘").build()).getFirst();

            assertThat(turn.labels()).extracting(TurnLabel::type)
                    .contains(TurnType.REQUEST, TurnType.VERIFICATION);
        }
    }

    @Nested
    class 수정_요청 {

        @Test
        void 아니로_시작하면_수정_요청이고_세부_유형을_붙인다() {
            UserTurn turn = afterWork("아니 한글로 대답을 해라");

            assertThat(turn.primary().type()).isEqualTo(TurnType.CORRECTION);
            assertThat(turn.labels()).extracting(TurnLabel::type, TurnLabel::subtype)
                    .contains(tuple(TurnType.CORRECTION, "NAMING"));
            assertThat(turn.primary().matchedPhrase()).isEqualTo("아니");
        }

        @Test
        void 문제를_짚으면_세부_유형별로_나눈다() {
            assertThat(afterWork("로그인하면 500 에러가 나. 고쳐 줘").hasLabel(TurnType.CORRECTION, "BUG")).isTrue();
            assertThat(afterWork("목록 조회가 너무 느려. N+1 같은데 다시 봐").hasLabel(TurnType.CORRECTION, "PERFORMANCE")).isTrue();
            assertThat(afterWork("컨트롤러에 로직이 다 들어가 있어. 책임 분리가 잘못됐어").hasLabel(TurnType.CORRECTION, "DESIGN")).isTrue();
            assertThat(afterWork("로그에 API 키가 그대로 노출돼. 이거 고쳐").hasLabel(TurnType.CORRECTION, "SECURITY")).isTrue();
            assertThat(afterWork("화면에 갈 버튼이 없잖아. 업로드 입력창을 좀 둬라. 이상해").hasLabel(TurnType.CORRECTION, "UX")).isTrue();
        }

        @Test
        void 제안이_없던_자리의_하지_마는_수정_요청() {
            UserTurn turn = afterWork("장면이라는 말좀 쓰지마");

            assertThat(turn.primary().type()).isEqualTo(TurnType.CORRECTION);
            assertThat(turn.hasLabel(TurnType.CORRECTION, "NAMING")).isTrue();
            assertThat(turn.hasType(TurnType.DECISION)).isFalse();
        }
    }

    @Nested
    class 잘못_잡지_않기 {

        @Test
        void 조건으로_쓴_말고_빼고는_수정_요청이_아니다() {
            assertThat(afterWork(".env 만 빼고 제출하면 되나?").hasType(TurnType.CORRECTION)).isFalse();
            assertThat(afterWork("OpenAI 말고 다른 거 추천할 거 있으면 그걸로 하고").hasType(TurnType.CORRECTION)).isFalse();
        }

        @Test
        void 단어_안에_든_별로는_무시한다() {
            assertThat(afterWork("파일별로 어떤 함수가 있는지 정리해 줘").hasType(TurnType.CORRECTION)).isFalse();
            assertThat(afterWork("디자인이 별로야").hasType(TurnType.CORRECTION)).isTrue();
        }

        @Test
        void 명세_속_검증이라는_단어는_검증_요청이_아니다() {
            assertThat(afterWork("CSV 덤프 기반 정합성 검증 파이프라인을 만드는 프로젝트야").hasType(TurnType.VERIFICATION)).isFalse();
            assertThat(afterWork("도커로 다시 올리고 테스트한 거 맞아?").hasLabel(TurnType.VERIFICATION, "RUN")).isTrue();
        }

        @Test
        void 첫_메시지에는_수정_요청을_붙이지_않는다() {
            UserTurn turn = analyzer.analyze(new Timeline().prompt("코드는 아직 쓰지 말고 계획만 정리해 줘").build()).getFirst();

            assertThat(turn.hasType(TurnType.CORRECTION)).isFalse();
            assertThat(turn.primary().type()).isEqualTo(TurnType.REQUEST);
        }

        @Test
        void 붙여_넣은_명세의_유형_목록은_세부_유형으로_세지_않는다() {
            UserTurn turn = second(new Timeline().prompt("시작").assistant("완료")
                    .promptWithPaste("이대로 바꿔 줘", "수정 요청: 버그, 성능, 설계, 보안. 테스트 추가 요구도 센다."));

            assertThat(turn.hasType(TurnType.CORRECTION)).isFalse();
            assertThat(turn.hasType(TurnType.VERIFICATION)).isFalse();
        }
    }

    @Nested
    class 검증_요청 {

        @Test
        void 테스트_엣지_케이스_직접_실행을_구분한다() {
            assertThat(afterWork("이 부분 테스트 추가해 줘").hasLabel(TurnType.VERIFICATION, "TEST")).isTrue();
            assertThat(afterWork("빈 파일이나 동시 업로드 같은 엣지 케이스도 봐").hasLabel(TurnType.VERIFICATION, "EDGE_CASE")).isTrue();
            assertThat(afterWork("실제 로그로 돌려 봐").hasLabel(TurnType.VERIFICATION, "RUN")).isTrue();
        }
    }

    @Nested
    class 거절과_결정 {

        @Test
        void AI가_물은_뒤의_선택은_결정() {
            UserTurn turn = afterProposal("Spring Boot로 진행");

            assertThat(turn.primary().type()).isEqualTo(TurnType.DECISION);
            assertThat(turn.primary().subtype()).isEqualTo("CHOOSE");
        }

        @Test
        void AI가_물은_뒤의_말고는_거절() {
            UserTurn turn = afterProposal("둘 다 말고 OAuth로 해");

            assertThat(turn.hasLabel(TurnType.DECISION, "REJECT")).isTrue();
        }

        @Test
        void 작업을_멈추고_되물으면_거절과_결정() {
            UserTurn turn = second(new Timeline().prompt("뼈대 만들어 줘").assistant("만드는 중")
                    .interrupt().prompt("아니 잠만 스프링부트를 한다는게 이런 프로젝트에 어울리는 언어로 하는건 별로인가?"));

            assertThat(turn.primary().type()).isEqualTo(TurnType.DECISION);
            assertThat(turn.primary().matchedPhrase()).isEqualTo("AI 작업을 멈추고 되물음");
        }

        @Test
        void 작업을_멈추고_고치라고_하면_수정_요청에_멈춘_표시를_붙인다() {
            UserTurn turn = second(new Timeline().prompt("문서 만들어 줘").assistant("만드는 중")
                    .interrupt().prompt("아니 노션에다 하라고"));

            assertThat(turn.primary().type()).isEqualTo(TurnType.CORRECTION);
            assertThat(turn.primary().matchedPhrase()).isEqualTo("작업을 멈추고 · 아니");
            assertThat(turn.primary().confidence()).isEqualTo(RuleBasedTurnClassifier.INTERRUPTED);
        }

        @Test
        void 작업을_멈추고_검증을_시키면_거절이_아니라_검증_요청() {
            UserTurn turn = second(new Timeline().prompt("로그인 만들어 줘").assistant("만드는 중")
                    .interrupt().prompt("테스트 돌려서 확인해 줘"));

            assertThat(turn.primary().type()).isEqualTo(TurnType.VERIFICATION);
            assertThat(turn.hasType(TurnType.DECISION)).isFalse();
        }

        @Test
        void 작업을_멈추고_아무_말도_안_읽히면_중단으로_남긴다() {
            UserTurn turn = second(new Timeline().prompt("문서 만들어 줘").assistant("만드는 중")
                    .interrupt().prompt("README부터 해 줘"));

            assertThat(turn.primary().matchedPhrase()).isEqualTo("AI 작업을 중단함");
        }

        @Test
        void AI_질문에_답하거나_계획을_반려하면_구조_신호로_결정() {
            List<UserTurn> turns = analyzer.analyze(new Timeline()
                    .prompt("인증 붙여 줘").question("방식은?").answer("세션")
                    .planAnswer(false, "캐시 말고 쿼리부터 고쳐").build());

            assertThat(turns.get(1).primary()).satisfies(l -> {
                assertThat(l.type()).isEqualTo(TurnType.DECISION);
                assertThat(l.subtype()).isEqualTo("CHOOSE");
                assertThat(l.confidence()).isEqualTo(RuleBasedTurnClassifier.STRUCTURAL);
            });
            assertThat(turns.get(2).hasLabel(TurnType.DECISION, "REJECT")).isTrue();
            assertThat(turns.get(2).hasLabel(TurnType.CORRECTION, "PERFORMANCE")).isTrue();
        }

        @Test
        void 제안에_동의만_한_메시지는_승인으로_표시하고_요청에서_뺀다() {
            UserTurn yes = afterProposal("Yes, set up git");
            UserTurn ok = afterProposal("응");

            assertThat(yes.approval()).isTrue();
            assertThat(ok.approval()).isTrue();
            assertThat(yes.primary().subtype()).isEqualTo("APPROVE");
            assertThat(afterProposal("응 근데 테스트는 꼭 돌려 봐").approval()).isFalse();
        }
    }

    @Nested
    class 방향_전환 {

        @Test
        void 기존과_변경을_나란히_쓰거나_방향을_바꾼다고_하면_방향_전환() {
            assertThat(afterWork("지금까지 만든 것의 방향을 바꾸려고 해").primary().type()).isEqualTo(TurnType.DIRECTION_CHANGE);
            assertThat(afterWork("기존: 트레일러처럼 보여 주기\n변경: 판단 과정을 보여 주기").primary().type())
                    .isEqualTo(TurnType.DIRECTION_CHANGE);
        }

        @Test
        void 붙여_넣은_글에서만_걸리면_확신도를_낮추고_표시한다() {
            UserTurn turn = second(new Timeline().prompt("시작").assistant("완료")
                    .promptWithPaste("이거 봐 줘", "방향을 바꾸려고 해. 기존: A 변경: B"));

            TurnLabel direction = turn.labels().stream()
                    .filter(l -> l.type() == TurnType.DIRECTION_CHANGE).findFirst().orElseThrow();
            assertThat(direction.matchedPhrase()).startsWith("붙여 넣은 글: ");
            assertThat(direction.confidence()).isLessThan(RuleBasedTurnClassifier.LEADING_MARKER);
        }
    }
}
