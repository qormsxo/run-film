package dev.runfilm.analysis;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param concurrency     동시에 돌릴 분석 작업 수. 분석은 CPU·메모리를 많이 쓰므로 작게 둔다.
 * @param queueCapacity   대기열 크기. 가득 차면 업로드 요청은 503을 받는다.
 * @param resumeOnStartup 서버가 켜질 때 끝나지 못한 작업(QUEUED, RUNNING)을 다시 실행할지
 */
@ConfigurationProperties("runfilm.analysis")
public record AnalysisProperties(Integer concurrency, Integer queueCapacity, Boolean resumeOnStartup) {

    public AnalysisProperties {
        concurrency = concurrency == null ? 2 : concurrency;
        queueCapacity = queueCapacity == null ? 50 : queueCapacity;
        resumeOnStartup = resumeOnStartup == null || resumeOnStartup;
    }
}
