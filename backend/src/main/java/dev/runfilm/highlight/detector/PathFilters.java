package dev.runfilm.highlight.detector;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 줄 수·모듈 계산에서 빼야 하는 생성물·의존성 파일 */
final class PathFilters {

    private static final Set<String> NOISE_DIRECTORIES = Set.of(
            "node_modules", "build", "dist", "target", "out", ".gradle", ".idea", ".vscode", "vendor",
            "__pycache__", ".next", ".venv", "venv", "coverage");
    private static final Pattern NOISE_FILE = Pattern.compile(
            "(?i)(package-lock\\.json|pnpm-lock\\.yaml|yarn\\.lock|\\.lock|\\.min\\.(js|css)|\\.map|gradle-wrapper\\.jar)$");

    private PathFilters() {
    }

    static boolean isNoise(String path) {
        if (path == null) {
            return true;
        }
        String normalized = path.replace('\\', '/');
        for (String segment : normalized.split("/")) {
            if (NOISE_DIRECTORIES.contains(segment.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return NOISE_FILE.matcher(normalized).find();
    }
}
