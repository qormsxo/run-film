package dev.runfilm.ingest.git.route;

import static dev.runfilm.ingest.git.route.SourceScanner.Syntax.PYTHON;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FastAPI 데코레이터에서 라우트를 찾는다.
 *
 * <p>지원: {@code @app.get(...)} 등 HTTP 메서드 데코레이터, {@code @router.api_route(..., methods=[...])},
 * 같은 파일 안의 {@code router = APIRouter(prefix="/items")} prefix, {@code path=} 키워드 인자.
 *
 * <p>한계: 다른 파일의 {@code include_router(router, prefix=...)}로 붙는 prefix는 반영하지 않는다.
 */
final class FastApiRouteParser {

    private static final Pattern APP_ASSIGNMENT = Pattern.compile(
            "(?m)^[ \\t]*([A-Za-z_]\\w*)\\s*(?::\\s*[\\w.\\[\\]]+\\s*)?=\\s*(?:[\\w.]+\\.)?(FastAPI|APIRouter)\\s*\\(");
    private static final Pattern DECORATOR = Pattern.compile(
            "(?m)^[ \\t]*@([A-Za-z_]\\w*)\\.(get|post|put|delete|patch|options|head|trace|api_route)\\s*\\(");
    /** 같은 파일에서 만든 객체가 아니어도 라우터로 볼 이름 (다른 파일에서 import한 router 등) */
    private static final Pattern ROUTER_LIKE_NAME = Pattern.compile("(?i)app|api|\\w*router");

    List<ApiRoute> parse(String file, String source) {
        if (!source.contains("@")) {
            return List.of();
        }
        SourceScanner.Scanned scanned = SourceScanner.scan(source, PYTHON);
        String text = scanned.text();
        String masked = scanned.masked();

        Map<String, String> prefixes = new HashMap<>();
        Matcher assignment = APP_ASSIGNMENT.matcher(masked);
        while (assignment.find()) {
            String args = arguments(text, masked, assignment.end() - 1);
            String prefix = "";
            if (assignment.group(2).equals("APIRouter") && args != null) {
                prefix = namedValue(args, "prefix");
            }
            prefixes.put(assignment.group(1), prefix == null ? "" : prefix);
        }

        Map<String, ApiRoute> routes = new LinkedHashMap<>();
        Matcher decorator = DECORATOR.matcher(masked);
        while (decorator.find()) {
            String target = decorator.group(1);
            if (!prefixes.containsKey(target) && !ROUTER_LIKE_NAME.matcher(target).matches()) {
                continue;
            }
            String args = arguments(text, masked, decorator.end() - 1);
            if (args == null) {
                continue;
            }
            String path = path(args);
            if (path == null) {
                continue;
            }
            String fullPath = SourceScanner.joinPath(prefixes.getOrDefault(target, ""), path);
            for (String method : methods(decorator.group(2), args)) {
                ApiRoute route = new ApiRoute(method, fullPath, RouteFramework.FASTAPI, file);
                routes.putIfAbsent(route.key(), route);
            }
        }
        return List.copyOf(routes.values());
    }

    private static String arguments(String text, String masked, int openParen) {
        int close = SourceScanner.matchParen(masked, openParen);
        return close < 0 ? null : text.substring(openParen + 1, close - 1);
    }

    private static String path(String args) {
        String positional = null;
        for (String argument : SourceScanner.splitArguments(args, PYTHON)) {
            SourceScanner.NamedArgument named = SourceScanner.namedArgument(argument);
            if (named == null) {
                if (positional == null) {
                    positional = argument;
                }
            } else if (named.name().equals("path")) {
                return SourceScanner.stringValue(named.value());
            }
        }
        return positional == null ? null : SourceScanner.stringValue(positional);
    }

    private static String namedValue(String args, String name) {
        for (String argument : SourceScanner.splitArguments(args, PYTHON)) {
            SourceScanner.NamedArgument named = SourceScanner.namedArgument(argument);
            if (named != null && named.name().equals(name)) {
                return SourceScanner.stringValue(named.value());
            }
        }
        return null;
    }

    private static List<String> methods(String decorator, String args) {
        if (!decorator.equals("api_route")) {
            return List.of(decorator.toUpperCase(Locale.ROOT));
        }
        for (String argument : SourceScanner.splitArguments(args, PYTHON)) {
            SourceScanner.NamedArgument named = SourceScanner.namedArgument(argument);
            if (named != null && named.name().equals("methods")) {
                return SourceScanner.stringValues(named.value(), PYTHON).stream()
                        .map(m -> m.toUpperCase(Locale.ROOT))
                        .toList();
            }
        }
        return List.of("GET"); // FastAPI api_route 기본값
    }
}
