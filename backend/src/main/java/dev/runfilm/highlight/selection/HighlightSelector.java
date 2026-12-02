package dev.runfilm.highlight.selection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import org.springframework.stereotype.Component;

/**
 * 후보 중에서 2분(설정값) 분량을 고르고 시간순으로 배치한다.
 *
 * <ol>
 *   <li>점수 높은 순으로, 시간 예산과 최대 개수 안에서 고른다. 이때 한 종류는 {@code maxPerKind}개까지만.</li>
 *   <li>자리가 남으면 종류 제한 없이 점수 순으로 채운다.</li>
 *   <li>그래도 최소 개수에 못 미치면 예산을 넘더라도 최소 개수까지 채운다 (후보가 있을 때만).</li>
 *   <li>고른 것을 시간순으로 정렬하고 각자의 시작 시점(offset)을 매긴다.</li>
 * </ol>
 * 후보가 최소 개수보다 적으면 있는 것만 돌려준다. 억지로 채우지 않는다.
 */
@Component
public class HighlightSelector {

    static final Comparator<Highlight> BY_SCORE = Comparator
            .comparingDouble(Highlight::score).reversed()
            .thenComparing(Highlight::occurredAt)
            .thenComparingInt(Highlight::triggerIndex);

    static final Comparator<Highlight> CHRONOLOGICAL = Comparator
            .comparing(Highlight::occurredAt)
            .thenComparingInt(Highlight::triggerIndex);

    public List<Highlight> select(List<Highlight> candidates, HighlightProperties props) {
        List<Highlight> ranked = candidates.stream().sorted(BY_SCORE).toList();
        List<Highlight> chosen = new ArrayList<>();
        Set<Highlight> taken = new HashSet<>();
        Map<HighlightKind, Integer> perKind = new EnumMap<>(HighlightKind.class);
        int[] seconds = {0};

        // 1차: 종류별 상한을 지키며
        for (Highlight h : ranked) {
            if (fits(h, chosen, seconds[0], props) && perKind.getOrDefault(h.kind(), 0) < props.maxPerKind()) {
                take(h, chosen, taken, perKind, seconds);
            }
        }
        // 2차: 남은 자리를 점수 순으로
        for (Highlight h : ranked) {
            if (!taken.contains(h) && fits(h, chosen, seconds[0], props)) {
                take(h, chosen, taken, perKind, seconds);
            }
        }
        // 3차: 최소 개수 보장
        for (Highlight h : ranked) {
            if (chosen.size() >= Math.min(props.minCount(), props.maxCount())) {
                break;
            }
            if (!taken.contains(h)) {
                take(h, chosen, taken, perKind, seconds);
            }
        }

        chosen.sort(CHRONOLOGICAL);
        List<Highlight> placed = new ArrayList<>(chosen.size());
        int offset = 0;
        for (Highlight h : chosen) {
            placed.add(h.withOffset(offset));
            offset += h.durationSeconds();
        }
        return placed;
    }

    private static boolean fits(Highlight h, List<Highlight> chosen, int seconds, HighlightProperties props) {
        return chosen.size() < props.maxCount() && seconds + h.durationSeconds() <= props.targetSeconds();
    }

    private static void take(Highlight h, List<Highlight> chosen, Set<Highlight> taken,
                             Map<HighlightKind, Integer> perKind, int[] seconds) {
        chosen.add(h);
        taken.add(h);
        perKind.merge(h.kind(), 1, Integer::sum);
        seconds[0] += h.durationSeconds();
    }
}
