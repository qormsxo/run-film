package dev.runfilm.judgment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import java.util.List;

import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.ingest.timeline.TimelineMerger;
import org.junit.jupiter.api.Test;

class TurnSegmenterTest {

    final TurnSegmenter segmenter = new TurnSegmenter();

    @Test
    void 사용자_메시지마다_턴을_나누고_사이의_AI_작업을_결과로_묶는다() {
        List<TimelineEvent> timeline = new Timeline()
                .prompt("로그인 API 만들어 줘")       // 0
                .assistant("만들겠습니다.")            // 1
                .edit("e1", "Auth.java")              // 2
                .command("c1", "./gradlew test")      // 3
                .result("c1", 1, "1 failed")          // 4
                .prompt("아니 bcrypt 써")              // 5
                .edit("e2", "Auth.java")              // 6
                .build();

        List<UserTurn> turns = segmenter.segment(timeline);

        assertThat(turns).hasSize(2);
        assertThat(turns.get(0).promptIndex()).isZero();
        assertThat(turns.get(0).resultIndexes()).containsExactly(1, 2, 3, 4);
        assertThat(turns.get(0).signals()).containsExactly(TurnSignal.FIRST_IN_SESSION);
        assertThat(turns.get(1).resultIndexes()).containsExactly(6);
        assertThat(turns.get(1).text()).isEqualTo("아니 bcrypt 써");
    }

    @Test
    void 직전에_본_AI_출력과_실패를_기록한다() {
        List<TimelineEvent> timeline = new Timeline()
                .prompt("테스트 돌려 줘")               // 0
                .command("c1", "./gradlew test")       // 1
                .result("c1", 1, "1 failed")           // 2
                .assistant("테스트 하나가 실패했습니다. 고칠까요?") // 3
                .prompt("응")                           // 4
                .build();

        UserTurn second = segmenter.segment(timeline).get(1);

        assertThat(second.sawIndexes()).containsExactly(2, 3);
        assertThat(second.signals()).contains(TurnSignal.AFTER_FAILURE, TurnSignal.AFTER_PROPOSAL);
    }

    @Test
    void 실패_뒤에_다시_성공했으면_실패를_본_것으로_치지_않는다() {
        List<TimelineEvent> timeline = new Timeline()
                .prompt("고쳐 줘")
                .command("c1", "./gradlew test").result("c1", 1, "fail")
                .command("c2", "./gradlew test").result("c2", 0, "ok")
                .assistant("통과했습니다.")
                .prompt("커밋해")
                .build();

        assertThat(segmenter.segment(timeline).get(1).signals()).doesNotContain(TurnSignal.AFTER_FAILURE);
    }

    @Test
    void 중단과_도구_거부는_다음_턴의_신호가_된다() {
        List<TimelineEvent> timeline = new Timeline()
                .prompt("README 써 줘")
                .command("c1", "rm -rf docs")
                .rejected("c1")
                .interrupt()
                .prompt("지우지 말고 원인부터 찾아")
                .build();

        UserTurn second = segmenter.segment(timeline).get(1);

        assertThat(second.signals()).contains(TurnSignal.INTERRUPTED_BEFORE, TurnSignal.TOOL_REJECTED);
        assertThat(second.sawIndexes()).contains(2);
    }

    @Test
    void AI_질문에_대한_답과_계획_승인은_따로_턴이_된다() {
        List<TimelineEvent> timeline = new Timeline()
                .prompt("인증 붙여 줘")
                .question("방식은?")
                .answer("세션")
                .planAnswer(false, "캐시 말고 쿼리부터")
                .build();

        List<UserTurn> turns = segmenter.segment(timeline);

        assertThat(turns).extracting(UserTurn::kind)
                .containsExactly(UserTurn.Kind.PROMPT, UserTurn.Kind.ANSWER, UserTurn.Kind.ANSWER);
        assertThat(turns.get(1).signals()).contains(TurnSignal.ANSWERED_QUESTION, TurnSignal.AFTER_PROPOSAL);
        assertThat(turns.get(1).text()).isEqualTo("Q → 세션");
        assertThat(turns.get(2).signals()).contains(TurnSignal.PLAN_REJECTED);
        assertThat(turns.get(2).text()).isEqualTo("캐시 말고 쿼리부터");
    }

    @Test
    void 붙여_넣은_글은_따로_둔다() {
        UserTurn turn = segmenter.segment(new Timeline().promptWithPaste("이 에러 봐", "NPE at Foo").build()).getFirst();

        assertThat(turn.text()).isEqualTo("이 에러 봐");
        assertThat(turn.pastedText()).isEqualTo("NPE at Foo");
    }

    @Test
    void 세션이_여러_개면_세션마다_나누고_커밋은_시각으로_붙인다() {
        Timeline builder = new Timeline()
                .session("a").prompt("A 작업")
                .session("b").prompt("B 작업");
        GitCommit commit = new GitCommit("abcdef1234", List.of(), "t", builder.now().plusSeconds(5),
                builder.now().plusSeconds(5), ZoneOffset.UTC, "feat: B", List.of(), List.of(), List.of());
        List<TimelineEvent> sessionEvents = builder.session("a").assistant("A 응답").build();
        List<TimelineEvent> timeline = new TimelineMerger().merge(sessionEvents, List.of(commit));

        List<UserTurn> turns = segmenter.segment(timeline);

        assertThat(turns).hasSize(2);
        assertThat(turns).allSatisfy(t -> assertThat(t.signals()).contains(TurnSignal.FIRST_IN_SESSION));
        int commitIndex = timeline.indexOf(timeline.stream().filter(e -> e.sessionId() == null).findFirst().orElseThrow());
        // 커밋 직전에 시작한 턴은 세션 b의 턴
        assertThat(turns.get(1).resultIndexes()).contains(commitIndex);
        assertThat(turns.get(0).resultIndexes()).doesNotContain(commitIndex);
    }

    @Test
    void 앱_조작_명령과_빈_메시지는_턴으로_치지_않는다() {
        List<TimelineEvent> timeline = new Timeline().prompt("작업 시작").build();
        List<TimelineEvent> withNoise = new java.util.ArrayList<>(timeline);
        withNoise.add(TimelineEvent.session(timeline.getLast().occurredAt().plusSeconds(1), "s1",
                dev.runfilm.ingest.timeline.EventType.USER_PROMPT, "/compact", null,
                java.util.Map.of("command", "/compact", "text", "/compact")));
        withNoise.add(TimelineEvent.session(timeline.getLast().occurredAt().plusSeconds(2), "s1",
                dev.runfilm.ingest.timeline.EventType.USER_PROMPT, "", null, java.util.Map.of("text", " ")));
        withNoise.add(TimelineEvent.session(timeline.getLast().occurredAt().plusSeconds(3), "s1",
                dev.runfilm.ingest.timeline.EventType.USER_PROMPT, "/review", null,
                java.util.Map.of("command", "/review", "text", "/review PR 12")));

        assertThat(segmenter.segment(withNoise)).extracting(UserTurn::text).containsExactly("작업 시작", "/review PR 12");
    }
}
