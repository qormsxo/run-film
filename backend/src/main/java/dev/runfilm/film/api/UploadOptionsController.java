package dev.runfilm.film.api;

import java.util.Arrays;
import java.util.List;

import dev.runfilm.film.application.UploadProperties;
import dev.runfilm.ingest.git.GitIngestProperties;
import dev.runfilm.ingest.session.SessionLogFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 업로드 화면이 입력칸과 안내를 그리는 데 쓰는 설정. 토큰 값 자체는 내보내지 않는다. */
@RestController
public class UploadOptionsController {

    private static final long MB = 1024 * 1024;

    private final UploadOptions options;

    public UploadOptionsController(UploadProperties uploads, GitIngestProperties git,
                                   @Value("${runfilm.upload.required-token:}") String requiredToken,
                                   @Value("${runfilm.highlight.llm-narration:false}") boolean aiSummary,
                                   @Value("${runfilm.highlight.llm-provider:cloudflare}") String aiProvider) {
        this.options = new UploadOptions(
                requiredToken != null && !requiredToken.isBlank(),
                uploads.maxSessionFiles(),
                uploads.maxSessionLogSize().toMegabytes(),
                uploads.maxTotalSize().toMegabytes(),
                git.maxBundleBytes() / MB,
                Arrays.stream(SessionLogFormat.values()).map(SessionLogFormat::name).toList(),
                aiSummary ? aiProvider : null);
    }

    /**
     * @param tokenRequired 올릴 때 X-Upload-Token 헤더가 필요한가
     * @param formats       읽을 수 있는 세션 로그 형식 (파일 내용으로 자동 판별)
     * @param aiProvider    AI 요약을 맡는 곳 (cloudflare, ollama). 꺼져 있으면 null
     */
    public record UploadOptions(boolean tokenRequired, int maxSessionFiles, long maxSessionLogMb, long maxTotalMb,
                                long maxBundleMb, List<String> formats, String aiProvider) {
    }

    @GetMapping("/api/films/options")
    public UploadOptions options() {
        return options;
    }
}
