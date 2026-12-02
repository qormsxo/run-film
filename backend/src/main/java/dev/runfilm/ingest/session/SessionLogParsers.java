package dev.runfilm.ingest.session;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/** 형식별 파서 모음 */
@Component
public class SessionLogParsers {

    private final Map<SessionLogFormat, SessionLogParser> parsers = new EnumMap<>(SessionLogFormat.class);

    public SessionLogParsers(List<SessionLogParser> parsers) {
        for (SessionLogParser parser : parsers) {
            if (this.parsers.put(parser.format(), parser) != null) {
                throw new IllegalStateException(parser.format() + " 파서가 둘 이상입니다");
            }
        }
    }

    public SessionLogParser get(SessionLogFormat format) {
        SessionLogParser parser = parsers.get(format);
        if (parser == null) {
            throw new SessionParseException(format.displayName() + " 로그는 아직 읽을 수 없습니다", null);
        }
        return parser;
    }
}
