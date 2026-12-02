package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.EventType;
import dev.runfilm.ingest.timeline.TimelineEvent;

/** 커밋 또는 세션 파일 이벤트에서 {@link DiffSummary}를 만든다. */
public final class Diffs {

    /** 라우트를 정의하는 줄 (API 하이라이트의 diff 조각을 이 줄 주변으로 잡는다) */
    static final Pattern ROUTE_LINE = Pattern.compile(
            "@(?:[\\w.]+\\.)?(?:Get|Post|Put|Delete|Patch|Request)Mapping\\b|@\\w+\\.(?:get|post|put|delete|patch|api_route)\\(");

    private Diffs() {
    }

    /**
     * @param include 포함할 파일 (생성물 등은 호출자가 거른다)
     * @param focus   diff 조각을 이 패턴이 나오는 곳 주변으로 잡는다. null이면 첫 hunk.
     */
    public static DiffSummary fromCommit(GitCommit commit, Predicate<GitFileChange> include, Pattern focus) {
        List<GitFileChange> files = commit.files().stream().filter(include).toList();
        if (files.isEmpty()) {
            return DiffSummary.empty();
        }
        int insertions = files.stream().mapToInt(GitFileChange::insertions).sum();
        int deletions = files.stream().mapToInt(GitFileChange::deletions).sum();
        List<GitFileChange> ranked = files.stream()
                .sorted(Comparator.comparingInt((GitFileChange f) -> f.insertions() + f.deletions()).reversed())
                .toList();
        List<DiffSummary.FileStat> top = ranked.stream()
                .limit(DiffSummary.TOP_FILES)
                .map(f -> new DiffSummary.FileStat(f.path(), f.changeType().name(), f.insertions(), f.deletions()))
                .toList();

        String excerpt = null;
        if (focus != null) {
            for (GitFileChange file : ranked) {
                excerpt = patchExcerpt(file.patch(), focus);
                if (excerpt != null) {
                    break;
                }
            }
        }
        if (excerpt == null) {
            for (GitFileChange file : ranked) {
                excerpt = patchExcerpt(file.patch(), null);
                if (excerpt != null) {
                    break;
                }
            }
        }
        return new DiffSummary(files.size(), insertions, deletions, false, top, excerpt);
    }

    /** 세션의 Write/Edit 이벤트들로 만든 요약. 실제 diff가 아니라 추정치다. */
    public static DiffSummary fromSessionEvents(List<TimelineEvent> fileEvents, Pattern focus) {
        if (fileEvents.isEmpty()) {
            return DiffSummary.empty();
        }
        Map<String, int[]> perFile = new LinkedHashMap<>();
        Map<String, String> change = new LinkedHashMap<>();
        String excerpt = null;
        for (TimelineEvent event : fileEvents) {
            Map<String, Object> attrs = DetectionContext.attributes(event);
            String path = event.filePath() == null ? "(알 수 없는 파일)" : event.filePath();
            int[] counts = perFile.computeIfAbsent(path, p -> new int[2]);
            String candidate;
            if (event.type() == EventType.FILE_WRITE) {
                counts[0] += attrs.get("lineCount") instanceof Integer n ? n : 0;
                change.putIfAbsent(path, "WRITE");
                candidate = writeExcerpt(String.valueOf(attrs.getOrDefault("content", "")), focus);
            } else {
                String oldString = String.valueOf(attrs.getOrDefault("oldString", ""));
                String newString = String.valueOf(attrs.getOrDefault("newString", ""));
                counts[0] += lineCount(newString);
                counts[1] += lineCount(oldString);
                change.putIfAbsent(path, "EDIT");
                candidate = editExcerpt(oldString, newString);
            }
            if (excerpt == null || (focus != null && candidate != null && focus.matcher(candidate).find()
                    && !focus.matcher(excerpt).find())) {
                excerpt = candidate;
            }
        }
        int insertions = perFile.values().stream().mapToInt(c -> c[0]).sum();
        int deletions = perFile.values().stream().mapToInt(c -> c[1]).sum();
        List<DiffSummary.FileStat> top = perFile.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> e.getValue()[0] + e.getValue()[1]).reversed())
                .limit(DiffSummary.TOP_FILES)
                .map(e -> new DiffSummary.FileStat(e.getKey(), change.get(e.getKey()), e.getValue()[0], e.getValue()[1]))
                .toList();
        return new DiffSummary(perFile.size(), insertions, deletions, true, top, excerpt);
    }

    /** unified diff에서 hunk 본문 일부. {@code focus}가 있으면 그 줄이 가운데쯤 오게 자른다. */
    static String patchExcerpt(String patch, Pattern focus) {
        if (patch == null || patch.isBlank()) {
            return null;
        }
        List<String> body = new ArrayList<>();
        boolean inHunk = false;
        for (String line : patch.split("\\R")) {
            if (line.startsWith("@@")) {
                inHunk = true;
                continue;
            }
            if (inHunk && (line.startsWith("+") || line.startsWith("-") || line.startsWith(" "))) {
                body.add(line);
            }
        }
        return window(body, focus);
    }

    private static String writeExcerpt(String content, Pattern focus) {
        if (content.isBlank()) {
            return null;
        }
        List<String> lines = content.lines().map(l -> "+" + l).toList();
        return window(lines, focus);
    }

    private static String editExcerpt(String oldString, String newString) {
        List<String> lines = new ArrayList<>();
        oldString.lines().forEach(l -> lines.add("-" + l));
        newString.lines().forEach(l -> lines.add("+" + l));
        return window(lines, null);
    }

    private static String window(List<String> lines, Pattern focus) {
        if (lines.isEmpty()) {
            return null;
        }
        int start = 0;
        if (focus != null) {
            int hit = -1;
            for (int i = 0; i < lines.size(); i++) {
                if (focus.matcher(lines.get(i)).find()) {
                    hit = i;
                    break;
                }
            }
            if (hit < 0) {
                return null;
            }
            start = Math.max(0, hit - 2);
        }
        int end = Math.min(lines.size(), start + DiffSummary.EXCERPT_MAX_LINES);
        return String.join("\n", lines.subList(start, end));
    }

    private static int lineCount(String text) {
        return text == null || text.isEmpty() ? 0 : (int) text.lines().count();
    }
}
