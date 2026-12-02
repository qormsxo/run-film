package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.ingest.git.ChangeType;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.springframework.stereotype.Component;

/**
 * 새 디렉터리(모듈)가 생긴 커밋.
 *
 * <p>이전 커밋까지 없던 디렉터리 중 가장 바깥쪽 것을 모듈로 본다. 예를 들어 {@code backend/}가 이미 있고
 * {@code backend/src/.../ingest/claudecode/} 아래에 파일 4개가 처음 생기면 모듈은 {@code .../ingest/claudecode}이다.
 * 파일이 설정한 개수 이상 생겨야 하고, 빌드 산출물·의존성 디렉터리는 뺀다.
 */
@Component
public class NewModuleDetector implements HighlightDetector {

    static final double BASE_SCORE = 55;

    @Override
    public List<Highlight> detect(DetectionContext context) {
        int minFiles = context.properties().moduleMinFiles();
        List<Highlight> highlights = new ArrayList<>();
        Set<String> knownDirectories = new HashSet<>();
        List<TimelineEvent> timeline = context.timeline();

        for (int i = 0; i < timeline.size(); i++) {
            if (!(timeline.get(i).detail() instanceof EventDetail.Commit commitDetail)) {
                continue;
            }
            GitCommit commit = commitDetail.commit();

            Map<String, List<String>> filesByModule = new LinkedHashMap<>();
            for (GitFileChange file : commit.files()) {
                if (!createsFile(file) || PathFilters.isNoise(file.path())) {
                    continue;
                }
                String module = outermostNewDirectory(file.path(), knownDirectories);
                if (module != null) {
                    filesByModule.computeIfAbsent(module, m -> new ArrayList<>()).add(file.path());
                }
            }
            for (GitFileChange file : commit.files()) {
                if (file.changeType() != ChangeType.DELETED) {
                    knownDirectories.addAll(directoriesOf(file.path()));
                }
            }

            filesByModule.values().removeIf(files -> files.size() < minFiles);
            if (filesByModule.isEmpty()) {
                continue;
            }
            highlights.add(toHighlight(commit, i, filesByModule));
        }
        return highlights;
    }

    private static Highlight toHighlight(GitCommit commit, int index, Map<String, List<String>> filesByModule) {
        List<String> modules = new ArrayList<>(filesByModule.keySet());
        List<String> shortNames = modules.stream().map(NewModuleDetector::displayName).toList();
        int fileCount = filesByModule.values().stream().mapToInt(List::size).sum();

        Set<String> moduleFiles = new HashSet<>();
        filesByModule.values().forEach(moduleFiles::addAll);
        DiffSummary diff = Diffs.fromCommit(commit, f -> moduleFiles.contains(f.path()), null);

        String perModule = modules.stream()
                .limit(3)
                .map(m -> displayName(m) + "/ 파일 " + filesByModule.get(m).size() + "개")
                .reduce((a, b) -> a + ", " + b)
                .orElse("");
        String description = perModule + (modules.size() > 3 ? " 외" : "") + " · 커밋 " + commit.shortSha() + " · "
                + commit.subject();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("modules", modules);
        details.put("files", fileCount);
        details.put("sha", commit.sha());

        double score = BASE_SCORE + Math.min(15, fileCount);
        return Highlight.candidate(HighlightKind.NEW_MODULE, commit.committedAt(),
                "새 모듈: " + Texts.listWithMore(shortNames, 3), description, diff, score, index, List.of(index), details);
    }

    private static boolean createsFile(GitFileChange file) {
        return file.changeType() == ChangeType.ADDED
                || file.changeType() == ChangeType.RENAMED
                || file.changeType() == ChangeType.COPIED;
    }

    /** 경로의 디렉터리 중 아직 없던 가장 바깥쪽 것. 모두 있던 디렉터리거나 최상위 파일이면 null. */
    static String outermostNewDirectory(String path, Set<String> known) {
        for (String directory : directoriesOf(path)) {
            if (!known.contains(directory)) {
                return directory;
            }
        }
        return null;
    }

    /** {@code a/b/c.txt} → [{@code a}, {@code a/b}] */
    static List<String> directoriesOf(String path) {
        String[] parts = path.replace('\\', '/').split("/");
        List<String> directories = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < parts.length - 1; i++) {
            if (!current.isEmpty()) {
                current.append('/');
            }
            current.append(parts[i]);
            directories.add(current.toString());
        }
        return directories;
    }

    /** 깊은 경로는 마지막 두 단계만 (예: {@code …/ingest/claudecode}) */
    static String displayName(String directory) {
        String[] parts = directory.split("/");
        return parts.length <= 2 ? directory : "…/" + parts[parts.length - 2] + "/" + parts[parts.length - 1];
    }
}
