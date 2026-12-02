package dev.runfilm.ingest.session;

import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** 세션 로그 파서들이 같이 쓰는 텍스트·JSON 도우미 */
public final class LogText {

    private static final Pattern TAG = Pattern.compile("</?[A-Za-z][\\w-]*(?:\\s[^<>\\n]*)?>");

    private LogText() {
    }

    /** cwd 아래 경로면 저장소 기준 상대 경로로 바꾼다 (git 커밋의 파일 경로와 맞추기 위해) */
    public static String relativize(String path, String cwd) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String normalized = path.replace('\\', '/');
        if (cwd != null && !cwd.isBlank()) {
            String base = cwd.replace('\\', '/');
            if (!base.endsWith("/")) {
                base += "/";
            }
            if (normalized.length() > base.length() && normalized.regionMatches(true, 0, base, 0, base.length())) {
                return normalized.substring(base.length());
            }
        }
        return normalized;
    }

    /** 태그를 걷어 낸 첫 번째 내용 있는 줄 */
    public static String summaryOf(String text) {
        String withoutTags = TAG.matcher(text).replaceAll("");
        for (String candidate : withoutTags.split("\\R")) {
            if (!candidate.isBlank()) {
                return candidate.strip();
            }
        }
        return firstLine(text);
    }

    public static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        for (String candidate : text.split("\\R")) {
            if (!candidate.isBlank()) {
                return candidate.strip();
            }
        }
        return "";
    }

    public static void putText(Map<String, Object> attributes, String key, String value, int max) {
        if (value == null) {
            return;
        }
        if (value.length() > max) {
            attributes.put(key, value.substring(0, max));
            attributes.put(key + "Truncated", true);
        } else {
            attributes.put(key, value);
        }
    }

    public static String text(JsonNode node) {
        return node != null && node.isString() ? node.stringValue() : null;
    }

    public static boolean bool(JsonNode node) {
        return node != null && node.isBoolean() && node.asBoolean();
    }

    public static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
