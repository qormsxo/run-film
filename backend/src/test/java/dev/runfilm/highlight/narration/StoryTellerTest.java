package dev.runfilm.highlight.narration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import dev.runfilm.common.Lang;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.judgment.UserTurn;
import org.junit.jupiter.api.Test;

class StoryTellerTest {

    final StoryTeller teller = new StoryTeller((i, c, max) -> "");
    static final Set<Integer> KNOWN = Set.of(0, 1, 2, 3);

    static String plan(String turns) {
        return "```json\n{\"offTopic\":[1,3,99],\"project\":\"필름을 만드는 서비스\",\"stages\":[{\"title\":\"첫 단계\","
                + "\"summary\":\"기능을 정함\",\"turns\":[" + turns + "]}]}\n```";
    }

    Story.Item item(String situation, String decision, String source) {
        return teller.parseItem(2, "{\"situation\":\"" + situation + "\",\"decision\":\"" + decision + "\"}", source);
    }

    @Test
    void 단계를_읽고_시간순으로_놓으며_없는_턴과_겹친_턴은_버린다() {
        StoryTeller.Plan plan = teller.parse(plan("2,0,50,0,3"), "기록", KNOWN);

        assertThat(plan.project()).isEqualTo("필름을 만드는 서비스");
        assertThat(plan.stages().getFirst().turns()).containsExactly(0, 2, 3);
        // 이야기에 쓴 턴과 없는 턴은 빼지 않는다
        assertThat(plan.offTopic()).containsExactly(1);
    }

    @Test
    void 쓸_수_없는_답이면_null() {
        assertThat(teller.parse("모르겠습니다", "기록", KNOWN)).isNull();
        assertThat(teller.parse("{\"stages\":[{", "기록", KNOWN)).isNull();
        assertThat(teller.parse(plan("0"), "기록", KNOWN)).isNull();
    }

    @Test
    void 판단_문장에_지어낸_이름이_있으면_버린다() {
        assertThat(item("", "Redis를 쓰라고 함", "빠르게 해 줘")).isNull();
        assertThat(item("", "Redis를 쓰라고 함", "Redis 써 줘").decision()).isEqualTo("Redis를 쓰라고 함");
        assertThat(item("Redis를 제안함", "속도를 지적함", "빠르게 해 줘").situation()).isEmpty();
    }

    @Test
    void AI가_한_일을_개발자가_한_일로_쓰면_버린다() {
        assertThat(item("", "마스킹 기능을 구현함", "기록")).isNull();
        assertThat(item("", "자동으로 요약되도록 함", "기록")).isNull();
        assertThat(item("", "마스킹 기능을 요구함", "기록")).isNotNull();
    }

    @Test
    void 긴_대화에서_뺄_말이_하나도_없으면_한_번_더_묻는다() {
        List<UserTurn> turns = IntStream.range(0, 12).mapToObj(i -> new UserTurn(i, "s", i, Instant.EPOCH,
                UserTurn.Kind.PROMPT, "기능 " + i, "", Set.of(), List.of(), List.of(), List.of(), false)).toList();
        List<Highlight> candidates = turns.stream().map(t -> Highlight.candidate(HighlightKind.REQUEST, Instant.EPOCH,
                "요청", "d", null, 1, t.index(), List.of(), Map.of("turn", t.index()))).toList();
        AtomicInteger plans = new AtomicInteger();
        StoryTeller retrying = new StoryTeller((rules, content, max) -> {
            if (!content.startsWith("<기록>")) {
                return "{\"situation\":\"\",\"decision\":\"기능을 요구함\"}";
            }
            String off = plans.incrementAndGet() == 1 ? "" : "5";
            return "{\"offTopic\":[" + off + "],\"stages\":[{\"title\":\"기능\",\"turns\":[0,1,2]}]}";
        });

        assertThat(retrying.tell(turns, Map.of(), candidates).offTopic()).containsExactly(5);
        assertThat(plans.get()).isEqualTo(2);
    }

    @Test
    void 영어_문장은_개발자가_한_말로_시작해야_하고_지어낸_코드_이름이_있으면_버린다() {
        String answer = "{\"situation\":\"The AI suggested adding a cache\",\"decision\":\"%s\"}";

        assertThat(teller.parseItem(1, answer.formatted("Asked to fix the N+1 query first"), "N+1 쿼리부터 고쳐", Lang.EN)
                .decision()).isEqualTo("Asked to fix the N+1 query first");
        assertThat(teller.parseItem(1, answer.formatted("Implemented the cache"), "캐시 넣어", Lang.EN)).isNull();
        assertThat(teller.parseItem(1, answer.formatted("Asked to use QueryDSL"), "쿼리 고쳐", Lang.EN)).isNull();
        assertThat(teller.parseItem(1, answer.formatted("캐시를 넣으라고 함"), "캐시 넣어", Lang.EN)).isNull();
    }
}
