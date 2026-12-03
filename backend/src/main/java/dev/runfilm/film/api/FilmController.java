package dev.runfilm.film.api;

import java.net.URI;
import java.util.List;

import dev.runfilm.common.Lang;
import dev.runfilm.analysis.AnalysisJobRunner;
import dev.runfilm.film.application.CreateFilmCommand;
import dev.runfilm.film.application.FilmQueryService;
import dev.runfilm.film.application.FilmUploadService;
import dev.runfilm.film.domain.AnalysisJob;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/films")
public class FilmController {

    static final String EDIT_TOKEN_HEADER = "X-Edit-Token";

    private final FilmUploadService uploadService;
    private final FilmQueryService queryService;
    private final AnalysisJobRunner jobRunner;
    private final PublicUrlProperties publicUrls;

    public FilmController(FilmUploadService uploadService, FilmQueryService queryService, AnalysisJobRunner jobRunner,
                          PublicUrlProperties publicUrls) {
        this.uploadService = uploadService;
        this.queryService = queryService;
        this.jobRunner = jobRunner;
        this.publicUrls = publicUrls;
    }

    /**
     * 세션 로그와 저장소 정보를 올리면 필름을 만들고 분석을 시작한다. 분석은 비동기라 바로 202를 돌려준다.
     * 진행 상황은 Location(= statusUrl)을 편집 토큰과 함께 조회한다.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FilmResponses.Created> create(
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String description,
            @RequestPart(name = "sessionLogs", required = false) List<MultipartFile> sessionLogs,
            @RequestPart(name = "repoBundle", required = false) MultipartFile repoBundle,
            @RequestParam(required = false) String repoPath,
            @RequestParam(defaultValue = "false") boolean aiSummary,
            @RequestParam(defaultValue = "ko") String lang) {
        var created = uploadService.create(new CreateFilmCommand(title, description, sessionLogs, repoBundle, repoPath,
                aiSummary, Lang.from(lang)));
        jobRunner.submit(created.jobId());

        String statusUrl = FilmResponses.statusUrl(created.filmId(), created.jobId());
        return ResponseEntity.accepted()
                .location(URI.create(statusUrl))
                .body(new FilmResponses.Created(created.filmId(), created.slug(), created.editToken(), created.jobId(),
                        statusUrl, publicUrls.filmPage(created.slug()), FilmResponses.apiUrl(created.slug())));
    }

    @GetMapping("/{filmId}/jobs/{jobId}")
    public FilmResponses.JobStatus jobStatus(
            @PathVariable long filmId,
            @PathVariable long jobId,
            @RequestHeader(name = EDIT_TOKEN_HEADER, required = false) String editToken) {
        var view = queryService.job(filmId, jobId, editToken);
        AnalysisJob job = view.job();
        return new FilmResponses.JobStatus(job.id(), job.filmId(), job.status().name(), job.step(), job.progress(),
                job.error(), job.attempts(), job.createdAt(), job.startedAt(), job.finishedAt(),
                publicUrls.filmPage(view.film().slug()));
    }
}
