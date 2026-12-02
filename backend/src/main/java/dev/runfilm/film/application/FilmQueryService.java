package dev.runfilm.film.application;

import java.util.List;

import dev.runfilm.film.domain.AnalysisJob;
import dev.runfilm.film.domain.AnalysisResultRepository;
import dev.runfilm.film.domain.AnalysisResultRepository.StoredHighlight;
import dev.runfilm.film.domain.AnalysisResultRepository.StoredTurn;
import dev.runfilm.film.domain.Film;
import dev.runfilm.film.domain.FilmRepository;
import dev.runfilm.film.domain.JobRepository;
import org.springframework.stereotype.Service;

@Service
public class FilmQueryService {

    private final FilmRepository films;
    private final JobRepository jobs;
    private final AnalysisResultRepository results;

    public FilmQueryService(FilmRepository films, JobRepository jobs, AnalysisResultRepository results) {
        this.films = films;
        this.jobs = jobs;
        this.results = results;
    }

    public record JobView(Film film, AnalysisJob job) {
    }

    /** 편집 토큰이 맞을 때만 작업 상태를 돌려준다 */
    public JobView job(long filmId, long jobId, String editToken) {
        Film film = films.findById(filmId)
                .filter(f -> EditTokens.matches(editToken, f.editTokenHash()))
                .orElseThrow(FilmNotFoundException::new);
        AnalysisJob job = jobs.find(jobId)
                .filter(j -> j.filmId() == filmId)
                .orElseThrow(FilmNotFoundException::new);
        return new JobView(film, job);
    }

    public record PublicFilm(Film film, List<StoredHighlight> highlights, List<StoredTurn> turns) {
    }

    /** slug로 공개 필름을 찾는다. 비공개(PRIVATE) 필름은 없는 것으로 답한다. */
    public PublicFilm publicFilm(String slug) {
        if (!EditTokens.looksLikeSlug(slug)) {
            throw new FilmNotFoundException();
        }
        Film film = films.findBySlug(slug)
                .filter(f -> f.visibility() == Film.Visibility.UNLISTED)
                .orElseThrow(FilmNotFoundException::new);
        boolean ready = film.status() == Film.FilmStatus.READY;
        return new PublicFilm(film,
                ready ? results.findVisibleHighlights(film.id()) : List.of(),
                ready ? results.findTurns(film.id()) : List.of());
    }
}
