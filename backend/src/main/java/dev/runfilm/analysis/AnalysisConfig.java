package dev.runfilm.analysis;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
class AnalysisConfig {

    static final String EXECUTOR = "analysisExecutor";

    /**
     * 분석 전용 스레드 풀. 크기가 정해진 풀 + 정해진 대기열이라 업로드가 몰려도 서버 자원이 무한정 쓰이지 않는다.
     * 종료할 때 실행 중인 작업을 기다리지 않는다: 끊긴 작업은 RUNNING으로 남고 다음 시작 때 다시 실행된다.
     */
    @Bean(name = EXECUTOR)
    ThreadPoolTaskExecutor analysisExecutor(AnalysisProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.concurrency());
        executor.setMaxPoolSize(properties.concurrency());
        executor.setQueueCapacity(properties.queueCapacity());
        executor.setThreadNamePrefix("analysis-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }
}
