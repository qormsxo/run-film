package dev.runfilm.analysis;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.runfilm.film.domain.AnalysisJob;
import dev.runfilm.film.domain.Film;
import dev.runfilm.film.domain.FilmRepository;
import dev.runfilm.film.domain.JobRepository;
import dev.runfilm.film.domain.SourceFile;
import dev.runfilm.film.domain.SourceFileRepository;
import dev.runfilm.highlight.HighlightEngine;
import dev.runfilm.highlight.HighlightReel;
import dev.runfilm.ingest.session.SessionParseException;
import dev.runfilm.ingest.session.SessionLogParsers;
import dev.runfilm.ingest.session.SessionParseResult;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitHistory;
import dev.runfilm.ingest.git.GitHistoryReader;
import dev.runfilm.ingest.git.GitIngestException;
import dev.runfilm.ingest.git.GitRepositoryOpener;
import dev.runfilm.ingest.git.OpenedRepository;
import dev.runfilm.ingest.masking.MaskingReport;
import dev.runfilm.ingest.masking.TimelineMasker;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.ingest.timeline.TimelineMerger;
import dev.runfilm.storage.LocalFileStorage;
import dev.runfilm.storage.StorageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 분석 작업 하나를 처리한다: 세션 로그 파싱 → 마스킹 → git 읽기 → 마스킹 → 병합 → 하이라이트 → 저장.
 *
 * <p>마스킹은 파싱 바로 다음에 한다. 그 뒤의 탐지, 저장, LLM narrator는 가린 데이터만 본다.
 * 원본 업로드 파일은 성공이든 실패든 끝나면 지운다 (가리기 전 비밀값이 들어 있으므로).
 */
@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    static final String GENERIC_ERROR = "분석 중 오류가 발생했습니다. 같은 파일로 다시 시도해도 실패하면 로그 형식을 확인하세요.";

    private final JobRepository jobs;
    private final FilmRepository films;
    private final SourceFileRepository sourceFiles;
    private final LocalFileStorage storage;
    private final StorageProperties storageProperties;
    private final SessionLogParsers sessionParsers;
    private final GitRepositoryOpener repositoryOpener;
    private final GitHistoryReader historyReader;
    private final TimelineMasker masker;
    private final TimelineMerger merger;
    private final HighlightEngine highlightEngine;
    private final AnalysisResultWriter writer;

    public AnalysisService(JobRepository jobs, FilmRepository films, SourceFileRepository sourceFiles,
                           LocalFileStorage storage, StorageProperties storageProperties,
                           SessionLogParsers sessionParsers, GitRepositoryOpener repositoryOpener,
                           GitHistoryReader historyReader, TimelineMasker masker, TimelineMerger merger,
                           HighlightEngine highlightEngine, AnalysisResultWriter writer) {
        this.jobs = jobs;
        this.films = films;
        this.sourceFiles = sourceFiles;
        this.storage = storage;
        this.storageProperties = storageProperties;
        this.sessionParsers = sessionParsers;
        this.repositoryOpener = repositoryOpener;
        this.historyReader = historyReader;
        this.masker = masker;
        this.merger = merger;
        this.highlightEngine = highlightEngine;
        this.writer = writer;
    }

    /** 작업을 가져와(claim) 실행한다. 이미 다른 곳에서 가져간 작업이면 아무것도 하지 않는다. */
    public void run(long jobId) {
        if (!jobs.claim(jobId)) {
            log.debug("작업 {}은 이미 실행 중이거나 끝났습니다", jobId);
            return;
        }
        AnalysisJob job = jobs.find(jobId).orElseThrow();
        long filmId = job.filmId();
        long started = System.nanoTime();
        try {
            AnalysisOutcome outcome = analyze(jobId, filmId);
            jobs.progress(jobId, "SAVING", 90);
            writer.save(filmId, jobId, outcome);
            log.info("필름 {} 분석 완료: 이벤트 {}개, 하이라이트 {}개, {}ms", filmId, outcome.timeline().size(),
                    outcome.reel().highlights().size(), (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException e) {
            String message = userMessage(e);
            log.warn("필름 {} 분석 실패: {}", filmId, message, e);
            jobs.markFailed(jobId, message);
            films.markStatus(filmId, Film.FilmStatus.FAILED);
        } finally {
            deleteRawFiles(filmId);
        }
    }

    AnalysisOutcome analyze(long jobId, long filmId) {
        List<SourceFile> sources = sourceFiles.findByFilm(filmId);
        MaskingReport report = new MaskingReport();

        jobs.progress(jobId, "PARSING_SESSIONS", 10);
        List<TimelineEvent> sessionEvents = new ArrayList<>();
        Set<String> sessionIds = new LinkedHashSet<>();
        Map<String, Integer> sessionFormats = new LinkedHashMap<>();
        int invalidLines = 0;
        for (SourceFile source : sources) {
            if (!source.kind().isSessionLog()) {
                continue;
            }
            SessionParseResult parsed = parseSession(source);
            sessionEvents.addAll(parsed.events());
            sessionIds.add(parsed.sessionId());
            sessionFormats.merge(source.kind().sessionFormat().name(), 1, Integer::sum);
            invalidLines += parsed.invalidLines();
        }
        jobs.progress(jobId, "READING_GIT", 30);
        GitHistory history = null;
        for (SourceFile source : sources) {
            if (source.kind() == SourceFile.SourceKind.GIT_BUNDLE || source.kind() == SourceFile.SourceKind.GIT_PATH) {
                history = readGit(source);
            }
        }

        // 세션과 커밋을 함께 가려야 한쪽에서 찾은 비밀값을 다른 쪽에서도 지울 수 있다
        jobs.progress(jobId, "MASKING", 45);
        TimelineMasker.Masked masked = masker.maskAll(sessionEvents,
                history == null ? List.of() : history.commits(), report);
        sessionEvents = masked.sessionEvents();
        List<GitCommit> commits = masked.commits();

        if (sessionEvents.isEmpty() && commits.isEmpty()) {
            throw new AnalysisException("분석할 이벤트가 없습니다. Claude Code·Cursor·Codex 세션 로그(.jsonl)가 맞는지 확인하세요.");
        }

        jobs.progress(jobId, "MERGING", 60);
        List<TimelineEvent> timeline = merger.merge(sessionEvents, commits);

        jobs.progress(jobId, "DETECTING_HIGHLIGHTS", 75);
        long beforeHighlights = System.nanoTime();
        HighlightReel reel = highlightEngine.build(timeline, films.aiSummaryRequested(filmId), films.language(filmId));
        log.info("필름 {} 하이라이트(AI 요약 포함) {}ms", filmId, (System.nanoTime() - beforeHighlights) / 1_000_000);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("sessions", sessionIds.size());
        stats.put("events", timeline.size());
        stats.put("commits", commits.size());
        stats.put("turns", reel.turns().size());
        stats.put("judgment", reel.summary().toStats());
        if (reel.story() != null) {
            stats.put("story", reel.story().toStats());
        }
        stats.put("highlights", reel.highlights().size());
        stats.put("highlightCandidates", reel.candidateCount());
        stats.put("filmSeconds", reel.totalSeconds());
        stats.put("maskedSecrets", report.total());
        stats.put("maskedByType", report.counts());
        stats.put("invalidLines", invalidLines);
        if (history != null) {
            stats.put("gitRef", history.ref());
            stats.put("gitTruncated", history.truncated());
        }
        stats.put("sessionFormats", sessionFormats);
        return new AnalysisOutcome(timeline, commits, reel, stats);
    }

    private SessionParseResult parseSession(SourceFile source) {
        if (source.storageKey() == null) {
            throw new AnalysisException(source.originalName() + ": 원본 파일이 없습니다");
        }
        try (InputStream in = storage.open(source.storageKey())) {
            SessionParseResult result = sessionParsers.get(source.kind().sessionFormat())
                    .parse(in, stripExtension(source.originalName()));
            sourceFiles.markParsed(source.id());
            return result;
        } catch (IOException e) {
            sourceFiles.markFailed(source.id(), "파일을 읽을 수 없습니다");
            throw new AnalysisException(source.originalName() + ": 파일을 읽을 수 없습니다");
        } catch (SessionParseException e) {
            sourceFiles.markFailed(source.id(), e.getMessage());
            throw e;
        }
    }

    private GitHistory readGit(SourceFile source) {
        try (OpenedRepository repository = source.kind() == SourceFile.SourceKind.GIT_BUNDLE
                ? repositoryOpener.openBundle(requireStored(source))
                : repositoryOpener.openLocal(Path.of(source.location()))) {
            GitHistory history = historyReader.read(repository.repository());
            sourceFiles.markParsed(source.id());
            return history;
        } catch (GitIngestException e) {
            sourceFiles.markFailed(source.id(), e.getMessage());
            throw e;
        }
    }

    private Path requireStored(SourceFile source) {
        if (source.storageKey() == null) {
            throw new AnalysisException(source.originalName() + ": 원본 파일이 없습니다");
        }
        return storage.localPath(source.storageKey());
    }

    private void deleteRawFiles(long filmId) {
        if (storageProperties.keepRaw()) {
            return;
        }
        try {
            storage.deleteFilm(filmId);
            sourceFiles.clearStorageKeys(filmId);
        } catch (RuntimeException e) {
            log.error("필름 {}의 원본 파일을 지우지 못했습니다", filmId, e);
        }
    }

    /** 사용자에게 보여 줘도 되는 메시지만 돌려준다. 그 밖의 예외는 내부 정보가 섞일 수 있어 일반 문구로 바꾼다. */
    static String userMessage(RuntimeException e) {
        if (e instanceof AnalysisException || e instanceof GitIngestException || e instanceof SessionParseException) {
            return e.getMessage();
        }
        return GENERIC_ERROR;
    }

    private static String stripExtension(String name) {
        return name.endsWith(".jsonl") ? name.substring(0, name.length() - ".jsonl".length()) : name;
    }
}
