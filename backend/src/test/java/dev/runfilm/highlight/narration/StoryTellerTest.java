package dev.runfilm.highlight.narration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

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
}
