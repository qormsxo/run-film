package dev.runfilm.film.application;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import dev.runfilm.film.domain.FilmRepository;
import dev.runfilm.film.domain.JobRepository;
import dev.runfilm.film.domain.SourceFile.SourceKind;
import dev.runfilm.film.domain.SourceFileRepository;
import dev.runfilm.ingest.git.GitIngestException;
import dev.runfilm.ingest.git.GitIngestProperties;
import dev.runfilm.ingest.git.GitRepositoryOpener;
import dev.runfilm.ingest.git.OpenedRepository;
import dev.runfilm.ingest.session.SessionLogFormat;
import dev.runfilm.ingest.session.SessionLogFormatDetector;
import dev.runfilm.storage.FileTooLargeException;
import dev.runfilm.storage.LocalFileStorage;
import dev.runfilm.storage.StoredFile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * 업로드를 검증하고 필름·원본 파일·분석 작업을 만든다. 분석 실행은 호출자가 {@code AnalysisJobRunner}에 맡긴다.
 *
 * <p>순서: 검증(파일 내용 앞부분까지) → 필름 행 생성 → 파일 저장 → 원본 기록·작업 생성(한 트랜잭션).
 * 중간에 실패하면 필름 행과 저장한 파일을 지운다.
 */
@Service
public class FilmUploadService {

    static final int TITLE_MAX = 100;
    static final int DESCRIPTION_MAX = 1000;
    private static final int SNIFF_BYTES = 4096;

    private final UploadProperties uploads;
    private final GitIngestProperties git;
    private final GitRepositoryOpener opener;
    private final LocalFileStorage storage;
    private final FilmRepository films;
    private final SourceFileRepository sourceFiles;
    private final JobRepository jobs;
    private final TransactionTemplate transaction;

    public FilmUploadService(UploadProperties uploads, GitIngestProperties git, GitRepositoryOpener opener,
                             LocalFileStorage storage, FilmRepository films, SourceFileRepository sourceFiles,
                             JobRepository jobs, TransactionTemplate transaction) {
        this.uploads = uploads;
        this.git = git;
        this.opener = opener;
        this.storage = storage;
        this.films = films;
        this.sourceFiles = sourceFiles;
        this.jobs = jobs;
        this.transaction = transaction;
    }

    /** @param editToken 원문은 이 응답에서만 돌려주고 저장하지 않는다 */
    public record CreatedFilm(long filmId, String slug, String editToken, long jobId) {
    }

    public CreatedFilm create(CreateFilmCommand command) {
        validate(command);

        String token = EditTokens.newToken();
        String slug = null;
        long filmId = -1;
        for (int attempt = 0; attempt < 3 && filmId < 0; attempt++) {
            slug = EditTokens.newSlug();
            try {
                filmId = films.insert(slug, command.title().strip(), blankToNull(command.description()), EditTokens.hash(token),
                        command.aiSummary(), command.lang());
            } catch (DuplicateKeyException e) {
                // slug가 겹친 경우: 새 slug로 다시
            }
        }
        if (filmId < 0) {
            throw new IllegalStateException("slug를 만들지 못했습니다");
        }

        try {
            long id = filmId;
            List<Pending> pending = storeFiles(id, command);
            long jobId = transaction.execute(status -> {
                for (Pending p : pending) {
                    sourceFiles.insert(id, p.kind(), p.originalName(), p.sizeBytes(), p.sha256(), p.storageKey(), p.location());
                }
                return jobs.insertQueued(id);
            });
            return new CreatedFilm(id, slug, token, jobId);
        } catch (RuntimeException e) {
            cleanup(filmId);
            throw e;
        }
    }

    private record Pending(SourceKind kind, String originalName, long sizeBytes, String sha256, String storageKey,
                           String location) {
    }

    private List<Pending> storeFiles(long filmId, CreateFilmCommand command) {
        List<Pending> pending = new java.util.ArrayList<>();
        Set<String> seenHashes = new HashSet<>();
        long sessionMax = uploads.maxSessionLogSize().toBytes();
        try {
            for (MultipartFile file : command.sessionLogs()) {
                StoredFile stored;
                try (InputStream in = file.getInputStream()) {
                    stored = storage.store(filmId, file.getOriginalFilename(), in, sessionMax);
                }
                if (!seenHashes.add(stored.sha256())) {
                    storage.delete(stored.key()); // 같은 파일을 두 번 올린 경우 하나만 쓴다
                    continue;
                }
                pending.add(new Pending(SourceKind.sessionLog(detectFormat(file)), displayName(file), stored.sizeBytes(),
                        stored.sha256(), stored.key(), null));
            }
            if (command.repoBundle() != null) {
                MultipartFile bundle = command.repoBundle();
                StoredFile stored;
                try (InputStream in = bundle.getInputStream()) {
                    stored = storage.store(filmId, bundle.getOriginalFilename(), in, git.maxBundleBytes());
                }
                pending.add(new Pending(SourceKind.GIT_BUNDLE, displayName(bundle), stored.sizeBytes(),
                        stored.sha256(), stored.key(), null));
            }
            if (command.repoPath() != null) {
                pending.add(new Pending(SourceKind.GIT_PATH, Path.of(command.repoPath()).getFileName().toString(), 0,
                        null, null, command.repoPath()));
            }
        } catch (FileTooLargeException e) {
            throw UploadRejectedException.tooLarge(e.getMessage());
        } catch (IOException e) {
            throw new IllegalStateException("업로드 파일을 저장하지 못했습니다", e);
        }
        return pending;
    }

    // ---- 검증 ----

    private void validate(CreateFilmCommand command) {
        String title = command.title() == null ? "" : command.title().strip();
        if (title.isEmpty()) {
            throw UploadRejectedException.badRequest("title은 필수입니다");
        }
        if (title.length() > TITLE_MAX) {
            throw UploadRejectedException.badRequest("title은 " + TITLE_MAX + "자 이하여야 합니다");
        }
        if (command.description() != null && command.description().length() > DESCRIPTION_MAX) {
            throw UploadRejectedException.badRequest("description은 " + DESCRIPTION_MAX + "자 이하여야 합니다");
        }

        List<MultipartFile> logs = command.sessionLogs();
        if (logs.isEmpty()) {
            throw UploadRejectedException.badRequest("세션 로그(.jsonl)를 1개 이상 올려야 합니다 (sessionLogs)");
        }
        if (logs.size() > uploads.maxSessionFiles()) {
            throw UploadRejectedException.badRequest("세션 로그는 최대 " + uploads.maxSessionFiles() + "개까지 올릴 수 있습니다");
        }
        long total = 0;
        for (MultipartFile log : logs) {
            String name = displayName(log);
            if (!name.toLowerCase(Locale.ROOT).endsWith(".jsonl")) {
                throw UploadRejectedException.badRequest(name + ": 세션 로그는 .jsonl 파일이어야 합니다");
            }
            if (log.getSize() > uploads.maxSessionLogSize().toBytes()) {
                throw UploadRejectedException.tooLarge(name + ": 세션 로그 하나는 최대 "
                        + uploads.maxSessionLogSize().toMegabytes() + "MB입니다");
            }
            detectFormat(log);
            total += log.getSize();
        }

        if (command.repoBundle() != null && command.repoPath() != null) {
            throw UploadRejectedException.badRequest("repoBundle과 repoPath는 함께 쓸 수 없습니다");
        }
        if (command.repoBundle() != null) {
            MultipartFile bundle = command.repoBundle();
            String name = displayName(bundle).toLowerCase(Locale.ROOT);
            if (!name.endsWith(".bundle") && !name.endsWith(".git")) {
                throw UploadRejectedException.badRequest("저장소는 git bundle 파일(.bundle)이어야 합니다");
            }
            if (bundle.getSize() > git.maxBundleBytes()) {
                throw UploadRejectedException.tooLarge("git bundle은 최대 " + git.maxBundleBytes() / (1024 * 1024) + "MB입니다");
            }
            if (!isGitBundle(bundle)) {
                throw UploadRejectedException.badRequest("git bundle 파일이 아닙니다. `git bundle create repo.bundle --all`로 만드세요");
            }
            total += bundle.getSize();
        }
        if (command.repoPath() != null) {
            validateRepoPath(command.repoPath());
        }
        if (total > uploads.maxTotalSize().toBytes()) {
            throw UploadRejectedException.tooLarge("업로드 전체 크기는 최대 " + uploads.maxTotalSize().toMegabytes() + "MB입니다");
        }
    }

    private void validateRepoPath(String repoPath) {
        try (OpenedRepository ignored = opener.openLocal(Path.of(repoPath))) {
            // 열리는지만 확인한다
        } catch (GitIngestException e) {
            throw UploadRejectedException.badRequest(e.getMessage());
        } catch (InvalidPathException e) {
            throw UploadRejectedException.badRequest("올바른 경로가 아닙니다");
        }
    }

    /** 앞부분을 보고 Claude Code·Cursor·Codex 중 어느 로그인지 고른다. 알 수 없으면 400 */
    static SessionLogFormat detectFormat(MultipartFile file) {
        String name = displayName(file);
        if (!startsWithJsonObject(file)) {
            throw UploadRejectedException.badRequest(name + ": JSON Lines 형식이 아닙니다");
        }
        try (InputStream in = file.getInputStream()) {
            return SessionLogFormatDetector.detect(in).orElseThrow(() -> UploadRejectedException.badRequest(
                    name + ": Claude Code, Cursor, Codex 중 어느 세션 로그인지 알 수 없습니다"));
        } catch (IOException e) {
            throw UploadRejectedException.badRequest(name + ": 파일을 읽을 수 없습니다");
        }
    }

    /** 첫 글자(공백·BOM 제외)가 '{' 인지 */
    static boolean startsWithJsonObject(MultipartFile file) {
        String head = head(file);
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            if (c == '﻿' || Character.isWhitespace(c)) {
                continue;
            }
            return c == '{';
        }
        return false;
    }

    static boolean isGitBundle(MultipartFile file) {
        String head = head(file);
        return head.startsWith("# v2 git bundle") || head.startsWith("# v3 git bundle");
    }

    private static String head(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return new String(in.readNBytes(SNIFF_BYTES), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw UploadRejectedException.badRequest(displayName(file) + ": 파일을 읽을 수 없습니다");
        }
    }

    private static String displayName(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "file" : file.getOriginalFilename().replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private void cleanup(long filmId) {
        try {
            storage.deleteFilm(filmId);
        } finally {
            films.delete(filmId);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
