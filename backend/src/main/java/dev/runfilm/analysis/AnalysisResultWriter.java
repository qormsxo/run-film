package dev.runfilm.analysis;

import dev.runfilm.film.domain.AnalysisResultRepository;
import dev.runfilm.film.domain.FilmRepository;
import dev.runfilm.film.domain.JobRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 분석 결과를 한 트랜잭션으로 저장한다. 이전 결과 삭제 → 새 결과 저장 → 필름 READY → 작업 SUCCEEDED가
 * 모두 되거나 모두 안 된다. 그래서 재분석이나 중간 실패 뒤에도 반쯤 저장된 필름이 보이지 않는다.
 */
@Component
class AnalysisResultWriter {

    private final AnalysisResultRepository results;
    private final FilmRepository films;
    private final JobRepository jobs;
    private final JsonMapper json;

    AnalysisResultWriter(AnalysisResultRepository results, FilmRepository films, JobRepository jobs, JsonMapper json) {
        this.results = results;
        this.films = films;
        this.jobs = jobs;
        this.json = json;
    }

    @Transactional
    public void save(long filmId, long jobId, AnalysisOutcome outcome) {
        results.deleteResults(filmId);
        results.insertEvents(filmId, outcome.timeline());
        results.insertCommits(filmId, outcome.commits());
        results.insertTurns(filmId, outcome.reel().turns(), outcome.reel().outcomes());
        results.insertHighlights(filmId, outcome.reel().highlights());
        var timeline = outcome.timeline();
        films.markReady(filmId,
                timeline.isEmpty() ? null : timeline.getFirst().occurredAt(),
                timeline.isEmpty() ? null : timeline.getLast().occurredAt(),
                json.writeValueAsString(outcome.stats()));
        jobs.markSucceeded(jobId);
    }
}
