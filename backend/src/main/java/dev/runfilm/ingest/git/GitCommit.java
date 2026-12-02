package dev.runfilm.ingest.git;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

import dev.runfilm.ingest.git.route.ApiRoute;

/**
 * 커밋 하나와 그 커밋에서 바뀐 내용.
 *
 * <p>머지 커밋은 첫 번째 부모와 비교한 변경만 담는다.
 *
 * @param committedAt   커미터 시각. 타임라인 정렬에 쓴다 (rebase 후 실제로 커밋이 만들어진 시각에 가깝다).
 * @param authoredAt    작성자 시각
 * @param zoneOffset    커미터의 시간대 (화면 표시용)
 * @param newRoutes     이 커밋에서 새로 생긴 API 라우트
 * @param removedRoutes 이 커밋에서 사라진 API 라우트
 */
public record GitCommit(
        String sha,
        List<String> parentShas,
        String authorName,
        Instant authoredAt,
        Instant committedAt,
        ZoneOffset zoneOffset,
        String message,
        List<GitFileChange> files,
        List<ApiRoute> newRoutes,
        List<ApiRoute> removedRoutes) {

    public GitCommit {
        Objects.requireNonNull(sha, "sha");
        Objects.requireNonNull(committedAt, "committedAt");
        parentShas = List.copyOf(parentShas);
        message = message == null ? "" : message;
        files = List.copyOf(files);
        newRoutes = List.copyOf(newRoutes);
        removedRoutes = List.copyOf(removedRoutes);
    }

    public String shortSha() {
        return sha.substring(0, Math.min(7, sha.length()));
    }

    /** 커밋 메시지 첫 줄 */
    public String subject() {
        int newline = message.indexOf('\n');
        return (newline < 0 ? message : message.substring(0, newline)).strip();
    }

    public boolean isMerge() {
        return parentShas.size() > 1;
    }

    public int insertions() {
        return files.stream().mapToInt(GitFileChange::insertions).sum();
    }

    public int deletions() {
        return files.stream().mapToInt(GitFileChange::deletions).sum();
    }
}
