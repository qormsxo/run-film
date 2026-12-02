package dev.runfilm.highlight;

import java.util.List;

/**
 * 하이라이트와 관련된 코드 변경 요약.
 *
 * @param approximate 세션 로그(Write/Edit)에서 계산해 실제 git diff와 다를 수 있으면 true
 * @param topFiles    변경이 큰 순서로 최대 몇 개
 * @param excerpt     화면에 보여 줄 짧은 diff 조각 (최대 {@value #EXCERPT_MAX_LINES}줄). 없으면 null.
 */
public record DiffSummary(
        int filesChanged,
        int insertions,
        int deletions,
        boolean approximate,
        List<FileStat> topFiles,
        String excerpt) {

    public static final int EXCERPT_MAX_LINES = 12;
    public static final int TOP_FILES = 5;

    public DiffSummary {
        topFiles = topFiles == null ? List.of() : List.copyOf(topFiles);
    }

    /** @param change ADDED, MODIFIED, DELETED, RENAMED, COPIED, WRITE, EDIT 중 하나 */
    public record FileStat(String path, String change, int insertions, int deletions) {
    }

    public static DiffSummary empty() {
        return new DiffSummary(0, 0, 0, false, List.of(), null);
    }

    public boolean isEmpty() {
        return filesChanged == 0;
    }

    /** 예: {@code 파일 3개 · +120 −45} */
    public String text() {
        if (isEmpty()) {
            return "코드 변경 없음";
        }
        return "파일 " + filesChanged + "개 · +" + insertions + " −" + deletions + (approximate ? " (추정)" : "");
    }
}
