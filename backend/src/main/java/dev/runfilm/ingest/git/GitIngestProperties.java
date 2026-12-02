package dev.runfilm.ingest.git;

import java.nio.file.Path;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param allowedRoots         로컬 저장소 경로로 읽어도 되는 상위 디렉터리. 비어 있으면 경로 입력은 꺼진다.
 *                             서버 파일을 마음대로 읽지 못하게 막는 장치이므로 배포 환경에서는 비워 둔다.
 * @param maxCommits           최근 커밋부터 최대 몇 개까지 읽을지
 * @param maxPatchChars        파일 하나의 patch 텍스트 최대 길이. 0이면 patch를 저장하지 않는다.
 * @param maxRouteFileBytes    라우트를 찾으려고 내용을 읽을 파일의 최대 크기
 * @param maxBundleBytes       업로드한 bundle 파일의 최대 크기
 */
@ConfigurationProperties("runfilm.git")
public record GitIngestProperties(
        List<Path> allowedRoots,
        Integer maxCommits,
        Integer maxPatchChars,
        Long maxRouteFileBytes,
        Long maxBundleBytes) {

    public GitIngestProperties {
        // 빈 문자열이 Path("")(= 현재 디렉터리)로 바뀌어 허용 범위가 넓어지지 않도록 걸러 낸다
        allowedRoots = allowedRoots == null ? List.of() : allowedRoots.stream()
                .filter(p -> p != null && !p.toString().isBlank())
                .toList();
        maxCommits = maxCommits == null ? 5_000 : maxCommits;
        maxPatchChars = maxPatchChars == null ? 20_000 : maxPatchChars;
        maxRouteFileBytes = maxRouteFileBytes == null ? 1_000_000L : maxRouteFileBytes;
        maxBundleBytes = maxBundleBytes == null ? 200L * 1024 * 1024 : maxBundleBytes;
    }

    public static GitIngestProperties defaults() {
        return new GitIngestProperties(null, null, null, null, null);
    }

    public GitIngestProperties withAllowedRoots(List<Path> roots) {
        return new GitIngestProperties(roots, maxCommits, maxPatchChars, maxRouteFileBytes, maxBundleBytes);
    }
}
