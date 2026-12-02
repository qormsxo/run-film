package dev.runfilm.highlight.detector;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 하이라이트 제목·설명을 만드는 문자열 도우미 */
final class Texts {

    private static final Pattern FAILURE_LINE = Pattern.compile(
            "(?i)(error|failed|failure|exception|assert|cannot|not found|undefined)");
    private static final Pattern EXIT_CODE_LINE = Pattern.compile("^(?:Error: )?Exit code \\d+");
    /** 긴 줄에서 원인이 시작되는 지점 (예: {@code ...Test.java:232: error: cannot find symbol}) */
    private static final Pattern CAUSE_MARKER = Pattern.compile(
            "(?i)\\b(?:error|exception|failed|failure)\\b\\s*[:\\[]|\\b\\w*(?:Error|Exception)\\b:");
    private static final int REASON_MAX = 80;

    private Texts() {
    }

    /** 실패 출력에서 원인을 가장 잘 보여 주는 한 줄 */
    static String failureReason(String output) {
        if (output == null) {
            return null;
        }
        for (String line : output.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || EXIT_CODE_LINE.matcher(trimmed).find()) {
                continue;
            }
            if (FAILURE_LINE.matcher(trimmed).find()) {
                // 경로·도구 이름이 앞에 길게 붙은 줄은 원인이 시작되는 곳부터 보여 준다
                if (trimmed.length() > 60) {
                    Matcher cause = CAUSE_MARKER.matcher(trimmed);
                    if (cause.find() && cause.start() > 0) {
                        trimmed = trimmed.substring(cause.start());
                    }
                }
                return shorten(trimmed, REASON_MAX);
            }
        }
        return null;
    }

    static String elapsed(Instant from, Instant to) {
        long seconds = Math.max(0, Duration.between(from, to).getSeconds());
        if (seconds < 60) {
            return seconds + "초";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + "분";
        }
        return (minutes / 60) + "시간 " + (minutes % 60) + "분";
    }

    /** 예: {@code A, B, C 외 2개} */
    static String listWithMore(List<String> items, int show) {
        if (items.size() <= show) {
            return String.join(", ", items);
        }
        return String.join(", ", items.subList(0, show)) + " 외 " + (items.size() - show) + "개";
    }

    static String fileName(String path) {
        if (path == null) {
            return "";
        }
        String normalized = path.replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
