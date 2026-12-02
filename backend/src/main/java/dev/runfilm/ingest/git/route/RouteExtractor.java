package dev.runfilm.ingest.git.route;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

/** 파일 확장자에 맞는 파서를 골라 소스 하나에서 라우트를 뽑는다. */
@Component
public class RouteExtractor {

    private final SpringRouteParser spring = new SpringRouteParser();
    private final FastApiRouteParser fastApi = new FastApiRouteParser();

    public boolean supports(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".py");
    }

    public List<ApiRoute> extract(String path, String source) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".java") || lower.endsWith(".kt")) {
            return spring.parse(path, source);
        }
        if (lower.endsWith(".py")) {
            return fastApi.parse(path, source);
        }
        return List.of();
    }
}
