package dev.runfilm.film.application;

import java.util.List;

import dev.runfilm.common.Lang;
import org.springframework.web.multipart.MultipartFile;

/**
 * @param sessionLogs Claude Code 세션 로그(.jsonl). 1개 이상.
 * @param repoBundle  {@code git bundle create repo.bundle --all} 로 만든 파일. 선택.
 * @param repoPath    서버에 있는 저장소 경로 (허용된 경우만). repoBundle과 함께 쓸 수 없다.
 * @param aiSummary   AI 요약에 동의했나
 * @param lang        AI가 쓸 문장의 언어
 */
public record CreateFilmCommand(
        String title,
        String description,
        List<MultipartFile> sessionLogs,
        MultipartFile repoBundle,
        String repoPath,
        boolean aiSummary,
        Lang lang) {

    public CreateFilmCommand(String title, String description, List<MultipartFile> sessionLogs,
                             MultipartFile repoBundle, String repoPath, boolean aiSummary) {
        this(title, description, sessionLogs, repoBundle, repoPath, aiSummary, Lang.KO);
    }

    public CreateFilmCommand {
        lang = lang == null ? Lang.KO : lang;
        sessionLogs = sessionLogs == null ? List.of() : sessionLogs.stream().filter(f -> f != null && !f.isEmpty()).toList();
        repoBundle = repoBundle == null || repoBundle.isEmpty() ? null : repoBundle;
        repoPath = repoPath == null || repoPath.isBlank() ? null : repoPath.strip();
    }
}
