package dev.runfilm.ingest.git;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.git.route.RouteExtractor;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.RawTextComparator;
import org.eclipse.jgit.lib.AbbreviatedObjectId;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.patch.FileHeader;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.springframework.stereotype.Component;

/**
 * 저장소의 커밋 기록을 읽어 커밋마다 바뀐 파일, 추가·삭제 줄 수, 새로 생긴 API 라우트를 뽑는다.
 *
 * <p>라우트는 diff 줄만 보지 않고, 바뀐 파일의 커밋 전·후 전체 내용에서 각각 라우트를 뽑아 비교한다.
 * 그래야 클래스 레벨 prefix를 반영할 수 있고, 메서드를 옮기기만 한 경우를 "새 라우트"로 잘못 보지 않는다.
 */
@Component
public class GitHistoryReader {

    private final RouteExtractor routeExtractor;
    private final GitIngestProperties properties;

    public GitHistoryReader(RouteExtractor routeExtractor, GitIngestProperties properties) {
        this.routeExtractor = routeExtractor;
        this.properties = properties;
    }

    /** HEAD(없으면 main, master, 첫 번째 브랜치 순)에서 닿는 커밋을 읽는다. */
    public GitHistory read(Repository repository) {
        return read(repository, null);
    }

    /** @param ref 시작할 ref (예: {@code refs/heads/main}). null이면 기본 규칙으로 고른다. */
    public GitHistory read(Repository repository, String ref) {
        try (ObjectReader reader = repository.newObjectReader();
             RevWalk walk = new RevWalk(reader)) {
            Ref start = resolveStart(repository, ref);
            ObjectId startId = start.getObjectId();
            if (startId == null) {
                throw new GitIngestException("커밋이 없는 저장소입니다");
            }
            walk.markStart(walk.parseCommit(startId));
            walk.sort(RevSort.COMMIT_TIME_DESC);

            List<RevCommit> newestFirst = new ArrayList<>();
            boolean truncated = false;
            for (RevCommit commit : walk) {
                if (newestFirst.size() >= properties.maxCommits()) {
                    truncated = true;
                    break;
                }
                newestFirst.add(commit);
            }
            Collections.reverse(newestFirst);

            List<GitCommit> commits = new ArrayList<>(newestFirst.size());
            try (RevWalk parents = new RevWalk(reader)) {
                for (RevCommit commit : newestFirst) {
                    commits.add(toCommit(repository, reader, parents, commit));
                }
            }
            return new GitHistory(start.getName(), commits, truncated);
        } catch (IOException e) {
            throw new GitIngestException("git 기록을 읽지 못했습니다", e);
        }
    }

    private static Ref resolveStart(Repository repository, String ref) throws IOException {
        if (ref != null) {
            Ref found = repository.findRef(ref);
            if (found == null) {
                throw new GitIngestException("ref를 찾을 수 없습니다: " + ref);
            }
            return found;
        }
        Ref head = repository.exactRef(Constants.HEAD);
        if (head != null && head.getObjectId() != null) {
            return head.isSymbolic() ? head.getTarget() : head;
        }
        for (String candidate : List.of(Constants.R_HEADS + "main", Constants.R_HEADS + "master")) {
            Ref branch = repository.exactRef(candidate);
            if (branch != null) {
                return branch;
            }
        }
        return repository.getRefDatabase().getRefsByPrefix(Constants.R_HEADS).stream()
                .findFirst()
                .orElseThrow(() -> new GitIngestException("브랜치가 없는 저장소입니다"));
    }

    private GitCommit toCommit(Repository repository, ObjectReader reader, RevWalk parents, RevCommit commit)
            throws IOException {
        RevCommit firstParent = commit.getParentCount() > 0 ? parents.parseCommit(commit.getParent(0)) : null;

        List<GitFileChange> files = new ArrayList<>();
        Map<String, ApiRoute> routesBefore = new LinkedHashMap<>();
        Map<String, ApiRoute> routesAfter = new LinkedHashMap<>();

        ByteArrayOutputStream patchBuffer = new ByteArrayOutputStream();
        try (DiffFormatter counter = newFormatter(repository, DisabledOutputStream.INSTANCE);
             DiffFormatter patcher = newFormatter(repository, patchBuffer)) {
            List<DiffEntry> entries = firstParent == null
                    ? counter.scan(new EmptyTreeIterator(), new CanonicalTreeParser(null, reader, commit.getTree()))
                    : counter.scan(firstParent.getTree(), commit.getTree());

            for (DiffEntry entry : entries) {
                files.add(toFileChange(entry, counter, patcher, patchBuffer));
                collectRoutes(reader, entry, routesBefore, routesAfter);
            }
        }

        PersonIdent author = commit.getAuthorIdent();
        PersonIdent committer = commit.getCommitterIdent();
        return new GitCommit(
                commit.getName(),
                Arrays.stream(commit.getParents()).map(RevCommit::getName).toList(),
                author.getName(),
                author.getWhenAsInstant(),
                committer.getWhenAsInstant(),
                committer.getZoneOffset(),
                commit.getFullMessage(),
                files,
                difference(routesAfter, routesBefore),
                difference(routesBefore, routesAfter));
    }

    private static DiffFormatter newFormatter(Repository repository, java.io.OutputStream out) {
        DiffFormatter formatter = new DiffFormatter(out);
        formatter.setRepository(repository);
        formatter.setDiffComparator(RawTextComparator.DEFAULT);
        formatter.setDetectRenames(true);
        return formatter;
    }

    private GitFileChange toFileChange(DiffEntry entry, DiffFormatter counter, DiffFormatter patcher,
                                       ByteArrayOutputStream patchBuffer) throws IOException {
        FileHeader header = counter.toFileHeader(entry);
        boolean binary = header.getPatchType() != FileHeader.PatchType.UNIFIED;
        int insertions = 0;
        int deletions = 0;
        for (Edit edit : header.toEditList()) {
            insertions += edit.getLengthB();
            deletions += edit.getLengthA();
        }

        String patch = null;
        boolean truncated = false;
        if (!binary && properties.maxPatchChars() > 0) {
            patchBuffer.reset();
            patcher.format(entry);
            patcher.flush();
            patch = patchBuffer.toString(StandardCharsets.UTF_8);
            if (patch.length() > properties.maxPatchChars()) {
                patch = patch.substring(0, properties.maxPatchChars());
                truncated = true;
            }
        }

        ChangeType type = switch (entry.getChangeType()) {
            case ADD -> ChangeType.ADDED;
            case MODIFY -> ChangeType.MODIFIED;
            case DELETE -> ChangeType.DELETED;
            case RENAME -> ChangeType.RENAMED;
            case COPY -> ChangeType.COPIED;
        };
        String path = type == ChangeType.DELETED ? entry.getOldPath() : entry.getNewPath();
        String oldPath = type == ChangeType.RENAMED || type == ChangeType.COPIED ? entry.getOldPath() : null;
        return new GitFileChange(type, path, oldPath, insertions, deletions, binary, patch, truncated);
    }

    private void collectRoutes(ObjectReader reader, DiffEntry entry,
                               Map<String, ApiRoute> before, Map<String, ApiRoute> after) throws IOException {
        if (entry.getChangeType() != DiffEntry.ChangeType.ADD && routeExtractor.supports(entry.getOldPath())) {
            String source = readText(reader, entry.getOldId());
            if (source != null) {
                routeExtractor.extract(entry.getOldPath(), source).forEach(r -> before.putIfAbsent(r.key(), r));
            }
        }
        if (entry.getChangeType() != DiffEntry.ChangeType.DELETE && routeExtractor.supports(entry.getNewPath())) {
            String source = readText(reader, entry.getNewId());
            if (source != null) {
                routeExtractor.extract(entry.getNewPath(), source).forEach(r -> after.putIfAbsent(r.key(), r));
            }
        }
    }

    private String readText(ObjectReader reader, AbbreviatedObjectId id) throws IOException {
        if (id == null || !id.isComplete()) {
            return null;
        }
        ObjectLoader loader = reader.open(id.toObjectId(), Constants.OBJ_BLOB);
        if (loader.getSize() > properties.maxRouteFileBytes()) {
            return null;
        }
        return new String(loader.getBytes(), StandardCharsets.UTF_8);
    }

    /** {@code left}에는 있고 {@code right}에는 없는 라우트 */
    private static List<ApiRoute> difference(Map<String, ApiRoute> left, Map<String, ApiRoute> right) {
        return left.entrySet().stream()
                .filter(e -> !right.containsKey(e.getKey()))
                .map(Map.Entry::getValue)
                .toList();
    }
}
