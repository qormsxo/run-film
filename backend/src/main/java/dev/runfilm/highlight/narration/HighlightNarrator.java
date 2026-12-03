package dev.runfilm.highlight.narration;

import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * 하이라이트의 문구를 쉽게 요약하는 확장 지점. 구현은 {@link AiNarrator}다.
 *
 * <p>기본은 꺼져 있고 원문을 그대로 쓴다. {@code runfilm.highlight.llm-narration=true}로 켠다.
 *
 * <p>규칙:
 * <ul>
 *   <li>선정이 끝난 하이라이트(최대 12개)에만 호출된다. 비용이 후보 수에 비례하지 않는다.</li>
 *   <li>제목·설명을 바꾸거나 요약을 더할 수 있다. 원문은 지우지 않는다. diff, 근거 이벤트, 점수 같은 사실 정보는 바꿀 수 없다.</li>
 *   <li>예외를 던지거나 null을 돌려주면 규칙 기반 문구를 그대로 쓴다. 실패해도 필름 생성은 멈추지 않는다.</li>
 *   <li>{@code evidence}는 비밀값 마스킹이 끝난 이벤트여야 한다. 외부 API로 보내기 전에 호출자가 보장한다.</li>
 * </ul>
 */
public interface HighlightNarrator {

    /**
     * @param highlight 규칙 기반으로 만든 하이라이트 (제목·설명·diff 요약 포함)
     * @param evidence  근거 이벤트 (highlight.evidenceIndexes 순서)
     * @return 새 제목·설명. 바꾸지 않으려면 null.
     */
    Narration narrate(Highlight highlight, List<TimelineEvent> evidence);
}
