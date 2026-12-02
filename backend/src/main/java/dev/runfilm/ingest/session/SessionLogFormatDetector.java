package dev.runfilm.ingest.session;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 파일 앞부분 몇 줄을 보고 어느 도구의 세션 로그인지 고른다. JSON 전체를 파싱하지 않고 줄 앞쪽의 키만 본다.
 *
 * <ul>
 *   <li>Claude Code: 줄이 parentUuid 또는 kebab-case type으로 시작하거나 sessionId가 있음</li>
 *   <li>Cursor: 줄이 role(user/assistant) 키로 시작하거나 type이 turn_ended</li>
 *   <li>Codex: {@code "type":"session_meta|response_item|event_msg|turn_context"} 와 {@code "payload"}</li>
 * </ul>
 */
public final class SessionLogFormatDetector {

    private static final int MAX_LINES = 50;
    private static final int PREFIX_CHARS = 4_096;

    private static final Pattern CODEX = Pattern.compile(
            "\"type\"\\s*:\\s*\"(?:session_meta|response_item|event_msg|turn_context|compacted)\".*\"payload\"\\s*:");
    private static final Pattern CURSOR = Pattern.compile(
            "^\\{\\s*(?:\"role\"\\s*:\\s*\"(?:user|assistant)\"|\"type\"\\s*:\\s*\"turn_ended\")");
    /** 대화 줄은 parentUuid로 시작하고, 앱 기록 줄은 kebab-case type(custom-title, file-history-snapshot 등)으로 시작한다 */
    private static final Pattern CLAUDE_CODE = Pattern.compile(
            "^\\{\\s*\"(?:parentUuid\"|type\"\\s*:\\s*\"[a-z]+(?:-[a-z]+)*\")|\"sessionId\"\\s*:");

    private SessionLogFormatDetector() {
    }

    public static Optional<SessionLogFormat> detect(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        Map<SessionLogFormat, Integer> votes = new EnumMap<>(SessionLogFormat.class);
        String line;
        int lines = 0;
        while (lines < MAX_LINES && (line = reader.readLine()) != null) {
            String prefix = stripBom(line.strip());
            if (prefix.isEmpty()) {
                continue;
            }
            lines++;
            if (prefix.length() > PREFIX_CHARS) {
                prefix = prefix.substring(0, PREFIX_CHARS);
            }
            SessionLogFormat format = classify(prefix);
            if (format != null) {
                votes.merge(format, 1, Integer::sum);
            }
        }
        return votes.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey);
    }

    static SessionLogFormat classify(String linePrefix) {
        if (CODEX.matcher(linePrefix).find()) {
            return SessionLogFormat.CODEX;
        }
        if (CURSOR.matcher(linePrefix).find()) {
            return SessionLogFormat.CURSOR;
        }
        if (CLAUDE_CODE.matcher(linePrefix).find()) {
            return SessionLogFormat.CLAUDE_CODE;
        }
        return null;
    }

    private static String stripBom(String s) {
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }
}
