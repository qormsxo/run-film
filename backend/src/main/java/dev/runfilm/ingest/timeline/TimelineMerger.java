package dev.runfilm.ingest.timeline;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import dev.runfilm.ingest.git.GitCommit;
import org.springframework.stereotype.Component;

/**
 * 세션 이벤트와 git 커밋을 시간순 하나의 타임라인으로 합친다.
 * 반환 목록의 인덱스가 곧 event.seq 이다.
 */
@Component
public class TimelineMerger {

    /**
     * 정렬 기준.
     *
     * <ol>
     *   <li>초 단위로 자른 시각 — git 커밋 시각은 초 단위라서, 세션 이벤트(밀리초)와 공정하게 비교하려면 같은 단위로 맞춘다.</li>
     *   <li>같은 초 안에서는 세션 이벤트가 먼저 — 커밋을 만든 {@code git commit} 명령(세션 이벤트)보다 커밋이 앞에 오지 않게 한다.</li>
     *   <li>그다음 실제 시각. 그래도 같으면 입력 순서를 유지한다 (안정 정렬).</li>
     * </ol>
     */
    static final Comparator<TimelineEvent> ORDER = Comparator
            .comparing((TimelineEvent e) -> e.occurredAt().truncatedTo(ChronoUnit.SECONDS))
            .thenComparing(e -> e.source() == EventSource.GIT)
            .thenComparing(TimelineEvent::occurredAt);

    /**
     * @param sessionEvents 세션 로그 파서가 만든 이벤트. 여러 세션이 섞여 있어도 되고, 정렬돼 있지 않아도 된다.
     *                      같은 시각의 이벤트는 넘겨준 순서를 유지한다.
     * @param commits       {@link dev.runfilm.ingest.git.GitHistoryReader}가 읽은 커밋
     */
    public List<TimelineEvent> merge(Collection<TimelineEvent> sessionEvents, Collection<GitCommit> commits) {
        List<TimelineEvent> timeline = new ArrayList<>(sessionEvents.size() + commits.size());
        for (TimelineEvent event : sessionEvents) {
            if (event.source() != EventSource.SESSION) {
                throw new IllegalArgumentException("세션 이벤트 목록에 " + event.source() + " 이벤트가 섞여 있습니다");
            }
            timeline.add(event);
        }
        for (GitCommit commit : commits) {
            timeline.add(TimelineEvent.commit(commit));
        }
        timeline.sort(ORDER);
        return List.copyOf(timeline);
    }
}
