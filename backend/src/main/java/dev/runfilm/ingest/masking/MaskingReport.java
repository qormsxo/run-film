package dev.runfilm.ingest.masking;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 무엇을 몇 건 가렸는지 세고, 가린 비밀값 자체도 기억한다.
 * 기억한 값은 {@link TimelineMasker}가 다른 곳(요약, 다른 출력, 커밋 메시지)에 다시 나타나면 지우는 데 쓴다.
 * 이 객체는 메모리에만 있고 저장하지 않는다. 스레드 안전하지 않다.
 */
public final class MaskingReport {

    /** 너무 흔해서 어디서나 지우면 글이 망가지는 값은 기억하지 않는다 (가린 그 자리에서만 가린다) */
    private static final Pattern WORTH_REMEMBERING = Pattern.compile(
            "^(?=.{6,}$)(?:.*[\\d\\W_].*|.{16,})$");

    /** 누구의 이름이라고 볼 수 없는 흔한 계정 이름. 이런 단어를 어디서나 지우면 글이 망가진다. */
    private static final Set<String> GENERIC_NAMES = Set.of(
            "user", "users", "admin", "administrator", "root", "ubuntu", "runner", "home", "public", "default",
            "shared", "guest", "vscode", "node", "app", "dev", "test", "tester", "owner", "info", "support",
            "contact", "hello", "noreply", "no-reply", "mail", "team", "git", "example", "staff", "wheel");

    private final Map<String, Integer> counts = new TreeMap<>();
    private final Set<String> secretValues = new LinkedHashSet<>();
    private final Set<String> identities = new LinkedHashSet<>();

    void add(String type, int count) {
        if (count > 0) {
            counts.merge(type, count, Integer::sum);
        }
    }

    void remember(String value) {
        String trimmed = value.strip();
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            trimmed = trimmed.length() >= 2 ? trimmed.substring(1, trimmed.length() - 1) : trimmed;
        }
        if (WORTH_REMEMBERING.matcher(trimmed).matches() && !trimmed.contains("\n")) {
            secretValues.add(trimmed);
        }
    }

    Set<String> secretValues() {
        return Set.copyOf(secretValues);
    }

    /**
     * 홈 경로의 사용자 이름, 이메일의 아이디처럼 사람을 가리키는 단어.
     * 경로·이메일 밖에 맨 단어로 나와도(예: {@code whoami} 출력, 인사말) 지우기 위해 기억한다.
     */
    void rememberIdentity(String value) {
        String name = value.strip().toLowerCase(java.util.Locale.ROOT);
        if (name.length() >= 3 && !GENERIC_NAMES.contains(name) && !name.chars().allMatch(Character::isDigit)
                && !name.startsWith("[")) {
            identities.add(name);
        }
    }

    Set<String> identities() {
        return Set.copyOf(identities);
    }

    public int total() {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** 종류별 건수 (예: GITHUB_TOKEN=2, ENV_VALUE=5) */
    public Map<String, Integer> counts() {
        return Map.copyOf(counts);
    }
}
