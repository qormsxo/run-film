package dev.runfilm.analysis;

import dev.runfilm.film.domain.Film;
import dev.runfilm.film.domain.FilmRepository;
import dev.runfilm.film.domain.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

/** 분석 작업을 스레드 풀에 맡기고, 서버가 다시 켜지면 끝나지 못한 작업을 이어서 돌린다. */
@Component
public class AnalysisJobRunner {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobRunner.class);
    static final String BUSY_MESSAGE = "분석 대기열이 가득 찼습니다. 잠시 후 다시 업로드하세요.";

    private final TaskExecutor executor;
    private final AnalysisService analysisService;
    private final JobRepository jobs;
    private final FilmRepository films;
    private final AnalysisProperties properties;

    public AnalysisJobRunner(@Qualifier(AnalysisConfig.EXECUTOR) TaskExecutor executor, AnalysisService analysisService,
                             JobRepository jobs, FilmRepository films, AnalysisProperties properties) {
        this.executor = executor;
        this.analysisService = analysisService;
        this.jobs = jobs;
        this.films = films;
        this.properties = properties;
    }

    /** @throws AnalysisQueueFullException 대기열이 가득 차서 받을 수 없을 때 (작업은 FAILED로 남는다) */
    public void submit(long jobId) {
        try {
            executor.execute(() -> analysisService.run(jobId));
        } catch (TaskRejectedException e) {
            jobs.markFailed(jobId, BUSY_MESSAGE);
            jobs.find(jobId).ifPresent(job -> films.markStatus(job.filmId(), Film.FilmStatus.FAILED));
            throw new AnalysisQueueFullException(BUSY_MESSAGE);
        }
    }

    /**
     * 서버가 꺼지면서 RUNNING에 멈춘 작업과 아직 시작하지 못한 QUEUED 작업을 다시 실행한다.
     * 각 작업은 실행할 때 claim으로 한 번만 가져가고, 결과 저장은 이전 결과를 지우고 다시 쓰므로 여러 번 실행해도 안전하다.
     * (서버를 여러 대 띄우는 구성에서는 RUNNING을 되돌리기 전에 소유자 확인이 더 필요하다)
     */
    @EventListener(ApplicationReadyEvent.class)
    public void resumeUnfinished() {
        if (!properties.resumeOnStartup()) {
            return;
        }
        for (long jobId : jobs.findUnfinishedIds()) {
            jobs.requeueIfRunning(jobId);
            try {
                submit(jobId);
                log.info("끝나지 못한 분석 작업 {}을 다시 실행합니다", jobId);
            } catch (AnalysisQueueFullException e) {
                log.warn("작업 {}을 다시 실행하지 못했습니다: 대기열이 가득 찼습니다", jobId);
            }
        }
    }

    public static class AnalysisQueueFullException extends RuntimeException {
        public AnalysisQueueFullException(String message) {
            super(message);
        }
    }
}
