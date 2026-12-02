package dev.runfilm.ingest.git.route;

import static dev.runfilm.ingest.git.route.SourceScanner.Syntax.C_LIKE;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spring MVC 매핑 어노테이션(Java, Kotlin)에서 라우트를 찾는다.
 *
 * <p>지원: {@code @GetMapping}·{@code @PostMapping}·{@code @PutMapping}·{@code @DeleteMapping}·{@code @PatchMapping},
 * {@code @RequestMapping(method = ...)}, 클래스 레벨 {@code @RequestMapping} prefix, {@code value=}/{@code path=},
 * 배열 표기({@code {...}}, {@code [...]}, {@code arrayOf(...)}), 여러 줄에 걸친 어노테이션.
 *
 * <p>한계: 다른 파일의 상수 값은 풀지 않고 {@code ${상수}}로 남긴다. 중첩 클래스는 바깥 클래스 prefix를 물려받지 않는다.
 */
final class SpringRouteParser {

    private static final Pattern MAPPING = Pattern.compile(
            "@(?:[\\w$]+\\.)*(GetMapping|PostMapping|PutMapping|DeleteMapping|PatchMapping|RequestMapping)\\b");
    private static final Pattern TYPE_DECLARATION = Pattern.compile(
            "(?<![.\\w$@])(?:class|interface)\\s+[A-Za-z_$][\\w$]*");
    private static final Pattern REQUEST_METHOD = Pattern.compile("RequestMethod\\.(\\w+)");
    private static final Pattern WORD = Pattern.compile("[\\w-]+");
    private static final Pattern ANNOTATION_NAME = Pattern.compile("@[\\w$.]+");
    private static final Set<String> MODIFIERS = Set.of(
            "public", "protected", "private", "abstract", "final", "static", "sealed", "non-sealed",
            "strictfp", "open", "internal", "data", "inner");

    List<ApiRoute> parse(String file, String source) {
        if (!source.contains("Mapping")) {
            return List.of();
        }
        SourceScanner.Scanned scanned = SourceScanner.scan(source, C_LIKE);
        String text = scanned.text();
        String masked = scanned.masked();

        TreeMap<Integer, List<String>> classPrefixes = new TreeMap<>();
        Matcher typeMatcher = TYPE_DECLARATION.matcher(masked);
        while (typeMatcher.find()) {
            classPrefixes.put(typeMatcher.start(), List.of(""));
        }

        List<Mapping> methodMappings = new ArrayList<>();
        Matcher m = MAPPING.matcher(masked);
        while (m.find()) {
            String name = m.group(1);
            int end = m.end();
            String args = "";
            int paren = SourceScanner.skipWhitespace(masked, end);
            if (paren < masked.length() && masked.charAt(paren) == '(') {
                int close = SourceScanner.matchParen(masked, paren);
                if (close < 0) {
                    continue;
                }
                args = text.substring(paren + 1, close - 1);
                end = close;
            }
            int typeAt = attachedTypeDeclaration(masked, end);
            if (typeAt >= 0) {
                if (name.equals("RequestMapping")) {
                    classPrefixes.put(typeAt, paths(args));
                }
            } else {
                methodMappings.add(new Mapping(m.start(), name, args));
            }
        }

        Map<String, ApiRoute> routes = new LinkedHashMap<>();
        for (Mapping mapping : methodMappings) {
            Map.Entry<Integer, List<String>> owner = classPrefixes.floorEntry(mapping.position());
            List<String> prefixes = owner == null ? List.of("") : owner.getValue();
            for (String prefix : prefixes) {
                for (String path : paths(mapping.args())) {
                    for (String method : methods(mapping.name(), mapping.args())) {
                        ApiRoute route = new ApiRoute(method, SourceScanner.joinPath(prefix, path), RouteFramework.SPRING, file);
                        routes.putIfAbsent(route.key(), route);
                    }
                }
            }
        }
        return List.copyOf(routes.values());
    }

    private record Mapping(int position, String name, String args) {
    }

    /**
     * 어노테이션 뒤에 다른 어노테이션과 제어자만 있고 곧바로 class/interface 선언이 오면 그 선언 위치를 돌려준다.
     * 메서드에 붙은 어노테이션이면 -1.
     */
    private static int attachedTypeDeclaration(String masked, int from) {
        int i = from;
        while (true) {
            i = SourceScanner.skipWhitespace(masked, i);
            if (i >= masked.length()) {
                return -1;
            }
            if (masked.charAt(i) == '@') {
                Matcher name = ANNOTATION_NAME.matcher(masked).region(i, masked.length());
                if (!name.lookingAt()) {
                    return -1;
                }
                i = SourceScanner.skipWhitespace(masked, name.end());
                if (i < masked.length() && masked.charAt(i) == '(') {
                    int close = SourceScanner.matchParen(masked, i);
                    if (close < 0) {
                        return -1;
                    }
                    i = close;
                }
                continue;
            }
            Matcher word = WORD.matcher(masked).region(i, masked.length());
            if (!word.lookingAt()) {
                return -1;
            }
            String w = word.group();
            if (w.equals("class") || w.equals("interface")) {
                return i;
            }
            if (!MODIFIERS.contains(w)) {
                return -1;
            }
            i = word.end();
        }
    }

    private static List<String> paths(String args) {
        if (args.isBlank()) {
            return List.of("");
        }
        String positional = null;
        for (String argument : SourceScanner.splitArguments(args, C_LIKE)) {
            SourceScanner.NamedArgument named = SourceScanner.namedArgument(argument);
            if (named == null) {
                if (positional == null) {
                    positional = argument;
                }
            } else if (named.name().equals("value") || named.name().equals("path")) {
                return SourceScanner.stringValues(named.value(), C_LIKE);
            }
        }
        return positional == null ? List.of("") : SourceScanner.stringValues(positional, C_LIKE);
    }

    private static List<String> methods(String annotation, String args) {
        return switch (annotation) {
            case "GetMapping" -> List.of("GET");
            case "PostMapping" -> List.of("POST");
            case "PutMapping" -> List.of("PUT");
            case "DeleteMapping" -> List.of("DELETE");
            case "PatchMapping" -> List.of("PATCH");
            default -> requestMappingMethods(args);
        };
    }

    private static List<String> requestMappingMethods(String args) {
        for (String argument : SourceScanner.splitArguments(args, C_LIKE)) {
            SourceScanner.NamedArgument named = SourceScanner.namedArgument(argument);
            if (named != null && named.name().equals("method")) {
                List<String> found = new ArrayList<>();
                Matcher m = REQUEST_METHOD.matcher(named.value());
                while (m.find()) {
                    found.add(m.group(1));
                }
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return List.of("ANY");
    }
}
