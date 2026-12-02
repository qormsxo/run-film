package dev.runfilm.ingest.claudecode;

import java.util.List;

import dev.runfilm.ingest.timeline.TimelineEvent;

/**
 * 세션 로그 파일 하나를 읽은 결과.
 *
 * @param sessionId    로그 안의 sessionId (없으면 호출자가 준 기본값)
 * @param events       파일에 나온 순서대로의 이벤트. 시간순 정렬은 {@link dev.runfilm.ingest.timeline.TimelineMerger}가 한다.
 * @param totalLines   읽은 줄 수 (빈 줄 제외)
 * @param invalidLines JSON이 깨졌거나 필수 필드가 없어 버린 줄 수
 * @param warnings     버린 줄에 대한 설명 (앞쪽 일부만)
 */
public record SessionParseResult(
        String sessionId,
        List<TimelineEvent> events,
        int totalLines,
        int invalidLines,
        List<String> warnings) {

    public SessionParseResult {
        events = List.copyOf(events);
        warnings = List.copyOf(warnings);
    }
}
