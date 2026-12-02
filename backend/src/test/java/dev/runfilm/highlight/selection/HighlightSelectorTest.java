package dev.runfilm.highlight.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import org.junit.jupiter.api.Test;

class HighlightSelectorTest {

    static final Instant T0 = Instant.parse("2026-11-30T10:00:00Z");

    final HighlightSelector selector = new HighlightSelector();

    static Highlight candidate(HighlightKind kind, int minute, double score) {
        return Highlight.candidate(kind, T0.plusSeconds(minute * 60L), kind + "@" + minute, "", DiffSummary.empty(),
                score, minute, List.of(minute), Map.of());
    }

    static int total(List<Highlight> highlights) {
        return highlights.stream().mapToInt(Highlight::durationSeconds).sum();
    }

    @Test
    void 후보가_많으면_2분_안에서_8에서_12개를_고른다() {
        List<Highlight> candidates = new ArrayList<>();
        HighlightKind[] kinds = HighlightKind.values();
        for (int i = 0; i < 30; i++) {
            candidates.add(candidate(kinds[i % kinds.length], i, 30 + (i * 7) % 60));
        }

        List<Highlight> selected = selector.select(candidates, HighlightProperties.defaults());

        assertThat(selected.size()).isBetween(8, 12);
        assertThat(total(selected)).isLessThanOrEqualTo(120);
        assertThat(selected).isSortedAccordingTo(HighlightSelector.CHRONOLOGICAL);
    }

    @Test
    void 시작_시점을_시간순으로_이어_붙인다() {
        List<Highlight> selected = selector.select(List.of(
                candidate(HighlightKind.NEW_MODULE, 5, 55),
                candidate(HighlightKind.TEST_RED_TO_GREEN, 1, 80),
                candidate(HighlightKind.API_CREATED, 3, 100)), HighlightProperties.defaults());

        assertThat(selected).extracting(Highlight::kind).containsExactly(
                HighlightKind.TEST_RED_TO_GREEN, HighlightKind.API_CREATED, HighlightKind.NEW_MODULE);
        assertThat(selected).extracting(Highlight::offsetSeconds).containsExactly(0, 12, 22);
    }

    @Test
    void 점수가_높은_후보를_먼저_고른다() {
        List<Highlight> candidates = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            HighlightKind kind = HighlightKind.values()[i % 5];
            candidates.add(candidate(kind, i, i == 17 ? 100 : 10 + i));
        }

        List<Highlight> selected = selector.select(candidates, HighlightProperties.defaults());

        assertThat(selected).extracting(Highlight::triggerIndex).contains(17);
        assertThat(selected).extracting(Highlight::triggerIndex).doesNotContain(0, 1, 2);
    }

    @Test
    void 한_종류가_점수를_독차지해도_1차에서는_종류별_상한을_지킨다() {
        List<Highlight> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            candidates.add(candidate(HighlightKind.API_CREATED, i, 90 - i)); // 점수 높음
        }
        for (int i = 10; i < 16; i++) {
            candidates.add(candidate(HighlightKind.NEW_MODULE, i, 20)); // 점수 낮음
        }
        HighlightProperties props = new HighlightProperties(120, 8, 8, 4, null, null, null, null, null);

        List<Highlight> selected = selector.select(candidates, props);

        assertThat(selected).hasSize(8);
        assertThat(selected).filteredOn(h -> h.kind() == HighlightKind.API_CREATED).hasSize(4);
        assertThat(selected).filteredOn(h -> h.kind() == HighlightKind.NEW_MODULE).hasSize(4);
    }

    @Test
    void 다른_종류가_없으면_2차에서_한_종류로도_채운다() {
        List<Highlight> candidates = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            candidates.add(candidate(HighlightKind.LARGE_REFACTOR, i, 50));
        }

        List<Highlight> selected = selector.select(candidates, HighlightProperties.defaults());

        assertThat(selected).hasSize(12);
        assertThat(total(selected)).isEqualTo(120);
    }

    @Test
    void 후보가_최소_개수보다_적으면_있는_것만_돌려준다() {
        List<Highlight> selected = selector.select(List.of(
                candidate(HighlightKind.API_CREATED, 1, 100),
                candidate(HighlightKind.NEW_MODULE, 2, 55)), HighlightProperties.defaults());

        assertThat(selected).hasSize(2);
    }

    @Test
    void 예산이_빠듯해도_최소_개수는_채운다() {
        List<Highlight> candidates = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            candidates.add(candidate(HighlightKind.TEST_RED_TO_GREEN, i, 80));
        }
        HighlightProperties props = new HighlightProperties(30, 8, 12, 4, null, null, null, null, null);

        assertThat(selector.select(candidates, props)).hasSize(8);
    }

    @Test
    void 후보가_없으면_빈_목록() {
        assertThat(selector.select(List.of(), HighlightProperties.defaults())).isEmpty();
    }
}
