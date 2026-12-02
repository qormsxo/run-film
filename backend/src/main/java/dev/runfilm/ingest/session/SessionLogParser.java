package dev.runfilm.ingest.session;

import java.io.InputStream;

/**
 * 세션 로그 한 파일을 {@link dev.runfilm.ingest.timeline.TimelineEvent} 목록으로 바꾼다. 형식마다 구현이 하나 있다.
 *
 * <p>모든 구현이 지키는 약속:
 * <ul>
 *   <li>사용자가 직접 쓴 메시지는 {@code USER_PROMPT}로, 붙여 넣은 글은 {@code pastedText} 속성으로 따로 둔다.</li>
 *   <li>AI의 질문에 사용자가 고른 답, 계획 승인·반려는 {@code USER_ANSWER}로 낸다.</li>
 *   <li>깨진 줄은 예외 없이 세고 넘어간다. 파일을 읽을 수 없을 때만 {@link SessionParseException}을 던진다.</li>
 * </ul>
 */
public interface SessionLogParser {

    SessionLogFormat format();

    /** @param fallbackSessionId 로그에 세션 id가 없을 때 쓸 값 (보통 파일 이름) */
    SessionParseResult parse(InputStream in, String fallbackSessionId);
}
