package dev.runfilm.highlight.detector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 셸 명령이 테스트인지, 빌드·실행 명령인지 가린다. */
final class CommandClassifier {

    /**
     * 프로그램 이름은 명령 토큰으로 나올 때만 인정한다 (앞이 줄 시작·공백·경로 구분자, 뒤가 공백).
     * 그래야 {@code -v runfilm-gradle-cache:/root/.gradle} 같은 인자 속 "gradle"을 명령으로 오해하지 않는다.
     */
    private static final Pattern TEST_COMMAND = Pattern.compile(
            "(?i)(?:^|(?<=[\\s/\\\\;&|(]))(?:"
                    + "gradlew?(?:\\.bat)?(?=\\s)[^\\n|;&]*?\\b(?:test|check)\\b"
                    + "|mvnw?(?:\\.cmd)?(?=\\s)[^\\n|;&]*?\\b(?:test|verify)\\b"
                    + "|(?:python3?\\s+-m\\s+)?pytest\\b"
                    + "|(?:npm|pnpm|yarn|bun)\\s+(?:run\\s+)?test\\b"
                    + "|npx\\s+(?:jest|vitest)\\b|jest\\b|vitest\\b"
                    + "|go\\s+test\\b|cargo\\s+test\\b|dotnet\\s+test\\b"
                    + ")");

    /** 실패했다가 고쳐지면 "에러 해결"로 볼 만한 프로그램. ls, grep 같은 조회 명령은 넣지 않는다. */
    private static final Set<String> BUILD_OR_RUN_PROGRAMS = Set.of(
            "gradle", "gradlew", "gradlew.bat", "mvn", "mvnw", "npm", "pnpm", "yarn", "bun", "npx", "node", "tsc",
            "python", "python3", "uv", "pip", "go", "cargo", "dotnet", "make", "docker", "java", "javac",
            "kotlinc", "deno", "flyway");

    private static final Pattern LEADING_CD = Pattern.compile("^\\s*cd\\s+(?:\"[^\"]*\"|'[^']*'|\\S+)\\s*(?:&&|;)\\s*");
    private static final Pattern ENV_ASSIGNMENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*=\\S*$");

    private CommandClassifier() {
    }

    static boolean isTest(String command) {
        return command != null && TEST_COMMAND.matcher(command).find();
    }

    /** 화면에 쓸 짧은 테스트 명령 이름 (예: {@code gradlew test}) */
    static String testLabel(String command) {
        Matcher m = TEST_COMMAND.matcher(command);
        return m.find() ? shorten(m.group().replaceAll("\\s+", " ").strip(), 40) : label(command);
    }

    /**
     * 같은 명령을 다시 실행했는지 비교하는 키 (프로그램 + 플래그가 아닌 인자 최대 2개).
     * 빌드·실행 명령이 아니면 null.
     */
    static String errorKey(String command) {
        List<String> tokens = tokens(command);
        if (tokens.isEmpty()) {
            return null;
        }
        String program = programName(tokens.getFirst());
        if (!BUILD_OR_RUN_PROGRAMS.contains(program)) {
            return null;
        }
        List<String> key = new ArrayList<>();
        key.add(program);
        for (String token : tokens.subList(1, tokens.size())) {
            if (key.size() == 3) {
                break;
            }
            if (!token.startsWith("-")) {
                key.add(token.toLowerCase(Locale.ROOT));
            }
        }
        return String.join(" ", key);
    }

    /** 화면에 쓸 짧은 명령 (앞의 cd, 환경 변수 제거) */
    static String label(String command) {
        List<String> tokens = tokens(command);
        return shorten(tokens.isEmpty() ? "" : String.join(" ", tokens), 40);
    }

    private static List<String> tokens(String command) {
        if (command == null) {
            return List.of();
        }
        String firstLine = command.strip().split("\\R", 2)[0];
        String withoutCd = LEADING_CD.matcher(firstLine).replaceFirst("");
        List<String> tokens = new ArrayList<>(List.of(withoutCd.strip().split("\\s+")));
        while (!tokens.isEmpty() && ENV_ASSIGNMENT.matcher(tokens.getFirst()).matches()) {
            tokens.removeFirst();
        }
        tokens.removeIf(String::isBlank);
        return tokens;
    }

    private static String programName(String token) {
        String name = token.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        return name.toLowerCase(Locale.ROOT).replaceAll("\\.(exe|cmd)$", "");
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
