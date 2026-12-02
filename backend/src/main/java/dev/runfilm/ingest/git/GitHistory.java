package dev.runfilm.ingest.git;

import java.util.List;

/**
 * 저장소에서 읽은 커밋 기록.
 *
 * @param ref       어느 ref에서 시작해 읽었는지 (예: refs/heads/main)
 * @param commits   오래된 커밋부터 시간순
 * @param truncated 최대 커밋 수를 넘어 오래된 커밋을 잘라냈으면 true
 */
public record GitHistory(String ref, List<GitCommit> commits, boolean truncated) {

    public GitHistory {
        commits = List.copyOf(commits);
    }
}
