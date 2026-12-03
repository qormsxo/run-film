package dev.runfilm.highlight.narration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 면접관이 보는 프로젝트 이야기. 대화 원문은 들어 있지 않다.
 *
 * @param project  무엇을 만든 프로젝트인지 한 문장. 쓸 수 없으면 빈 문자열.
 * @param stages   시간순 단계
 * @param offTopic 프로젝트와 상관없어 뺀 턴 번호
 */
public record Story(String project, List<Stage> stages, Set<Integer> offTopic) {

    public Story {
        stages = List.copyOf(stages);
        offTopic = Set.copyOf(offTopic);
    }

    public record Stage(String title, String summary, List<Item> items) {
        public Stage {
            items = List.copyOf(items);
        }
    }

    /**
     * @param situation 개발자가 판단하기 전의 상황. 쓸 수 없으면 빈 문자열.
     * @param decision  개발자가 요구하거나 판단한 것
     */
    public record Item(int turn, String situation, String decision) {
    }

    public Map<String, Object> toStats() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Stage stage : stages) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("title", stage.title());
            map.put("summary", stage.summary());
            list.add(map);
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("project", project);
        stats.put("stages", list);
        stats.put("offTopic", offTopic.size());
        return stats;
    }
}
