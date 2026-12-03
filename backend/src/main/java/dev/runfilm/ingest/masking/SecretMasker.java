package dev.runfilm.ingest.masking;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 텍스트에서 비밀값과 개인 정보를 가린다.
 *
 * <p>원칙: 덜 가리는 것보다 더 가리는 쪽을 택한다. 공개 링크로 나가는 데이터라서다.
 * 다만 소스 코드의 변수 대입({@code password = request.password();})처럼 비밀값이 아닌 것은 가능한 한 남긴다.
 *
 * <p>가린 자리는 {@code [MASKED:종류]}로 바뀐다. 홈 디렉터리의 사용자 이름은 {@code [USER]}로 바뀐다.
 */
public final class SecretMasker {

    private static final String SECRET_GROUP = "secret";
    /** 패턴으로 늘 찾을 수 있거나(이메일), 비밀값이 아닌 것(사용자 이름), 여러 줄(개인키)은 값 자체를 기억하지 않는다 */
    private static final java.util.Set<String> NOT_REMEMBERED = java.util.Set.of("EMAIL", "HOME_PATH", "PRIVATE_KEY");
    static final String KNOWN_SECRET = "KNOWN_SECRET";

    /**
     * @param type    가린 종류 (리포트와 치환 문자열에 쓴다)
     * @param pattern {@code secret} 이름의 그룹이 있으면 그 부분만, 없으면 일치한 전체를 가린다
     */
    private record Rule(String type, Pattern pattern, String replacement) {
        Rule(String type, String regex) {
            this(type, Pattern.compile(regex), "[MASKED:" + type + "]");
        }

        Rule(String type, String regex, int flags) {
            this(type, Pattern.compile(regex, flags), "[MASKED:" + type + "]");
        }
    }

    private static final String SECRET_NAME =
            "(?:secret|password|passwd|pwd|token|api[_-]?key|apikey|access[_-]?key|private[_-]?key|client[_-]?secret|credentials?)";

    /** 값이 아닌 것: 설정 자리표시자 ${X}, 이미 가린 값, 숫자, 불리언·null (예: max-tokens: 4000) */
    private static final String NOT_A_SECRET_VALUE =
            "(?!\\$\\{)(?!\\[MASKED)(?!\\d{1,9}(?:[\"'\\s]|$))(?!(?i:true|false|null|none)(?:[\"'\\s]|$))";

    /** 순서가 중요하다: 구체적인 형식의 토큰을 먼저, 일반적인 "키 = 값" 규칙을 나중에. */
    private static final List<Rule> RULES = List.of(
            new Rule("PRIVATE_KEY",
                    "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|\\z)"),
            new Rule("AWS_ACCESS_KEY", "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"),
            new Rule("GITHUB_TOKEN", "\\b(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,})"),
            new Rule("ANTHROPIC_API_KEY", "\\bsk-ant-[A-Za-z0-9_-]{20,}"),
            new Rule("OPENAI_API_KEY", "\\bsk-(?:proj-|svcacct-)?[A-Za-z0-9_-]{20,}"),
            new Rule("STRIPE_KEY", "\\b(?:sk|rk)_(?:live|test)_[0-9A-Za-z]{16,}"),
            new Rule("SLACK_TOKEN", "\\bxox[abposr]-[0-9A-Za-z-]{10,}"),
            new Rule("GOOGLE_API_KEY", "\\bAIza[0-9A-Za-z_-]{35}"),
            new Rule("NPM_TOKEN", "\\bnpm_[A-Za-z0-9]{36}\\b"),
            new Rule("JWT", "\\beyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"),
            new Rule("BEARER_TOKEN", "(?i)\\bBearer\\s+(?<secret>(?!\\[MASKED)[A-Za-z0-9._~+/=-]{12,})"),
            // postgres://user:pass@host → 비밀번호만
            new Rule("URL_PASSWORD", "\\b[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s:/@]+:(?<secret>[^\\s@/]+)(?=@)"),
            // ?password=..., &token=...
            new Rule("QUERY_SECRET",
                    "(?i)[?&;](?:password|pwd|token|api[_-]?key|secret|access[_-]?token)=(?<secret>[^&;\\s\"']+)"),
            // --password=..., --api-key ...  (셸 변수 $X는 값이 아니므로 남긴다)
            new Rule("CLI_SECRET",
                    "(?i)--(?:password|passwd|token|api[-_]?key|secret|client[-_]?secret)(?:=|\\s+)(?<secret>(?![$\\[])[^\\s\"']+|\"[^\"]*\"|'[^']*')"),
            // "apiKey": "abc...",  password = 'abc...'  (따옴표로 감싼 리터럴)
            new Rule("SECRET_LITERAL",
                    "(?i)\\b[\\w.-]*" + SECRET_NAME + "[\\w.-]*[\"']?\\s*[:=]\\s*(?<q>[\"'])(?<secret>" + NOT_A_SECRET_VALUE + "[^\"'\\s]{4,})(?=\\k<q>)"),
            // .env / properties / yaml 형식:  DB_PASSWORD=abc  password: abc
            // 값이 ; ( ) 를 포함하면 코드 문장으로 보고 남긴다.
            new Rule("SECRET_ASSIGNMENT",
                    "^[ \\t]*[+\\- ]?[ \\t]*(?:export[ \\t]+)?(?:[A-Za-z_][\\w.-]*)?" + SECRET_NAME + "[\\w.-]*[ \\t]*[=:][ \\t]*"
                            + "(?<secret>" + NOT_A_SECRET_VALUE + "[^\\s\"'#;()][^\\s#;()]{3,})[ \\t]*$",
                    Pattern.CASE_INSENSITIVE | Pattern.MULTILINE),
            new Rule("EMAIL", "\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}\\b"),
            new Rule("HOME_PATH",
                    Pattern.compile("(?i)\\b[A-Z]:[\\\\/]+(?:Users|Documents and Settings)[\\\\/]+(?<secret>[^\\\\/\\s\"':*?<>|\\[]+)"),
                    "[USER]"),
            new Rule("HOME_PATH",
                    Pattern.compile("(?<![\\w.])/(?:home|Users)/(?<secret>[^/\\s\"':\\[]+)"),
                    "[USER]"),
            // Git Bash(/c/Users/x), WSL(/mnt/c/Users/x) 형식
            new Rule("HOME_PATH",
                    Pattern.compile("(?i)(?<![\\w.])(?:/mnt)?/[a-z]/(?:Users|home)/(?<secret>[^/\\s\"':\\[\\\\]+)"),
                    "[USER]"),
            // ls -l 출력의 소유자·그룹 열 (예: drwxr-xr-x 1 hong 197609 0 Dec 2 .)
            // JSON 안에 이스케이프된 출력(\n 두 글자)도 처리한다
            new Rule("HOME_PATH",
                    Pattern.compile("(?m)(?:^|(?<=\\\\n)|(?<=\\s))[-dlcbps][rwxsStT-]{9}[.@+]?[ \\t]+\\d+[ \\t]+(?<secret>(?!\\[USER)[^\\s\\\\]+[ \\t]+[^\\s\\\\]+)"),
                    "[USER] [GROUP]"));

    /**
     * .env 파일 내용: 이름과 상관없이 모든 KEY=VALUE의 값을 가린다.
     * diff 줄(+, -, 공백 시작)과 Read 도구 출력의 줄 번호 접두어({@code 12\t}, {@code 12→})도 처리한다.
     */
    private static final Rule ENV_VALUE = new Rule("ENV_VALUE",
            "^[ \\t]*(?:\\d+(?:\\t|→)[ \\t]*)?[+\\- ]?[ \\t]*(?:export[ \\t]+)?[A-Za-z_][A-Za-z0-9_.]*[ \\t]*=[ \\t]*(?<secret>(?!\\[MASKED)\\S.*?)[ \\t]*$",
            Pattern.MULTILINE);

    /** 일반 텍스트 (프롬프트, 명령, 출력, 코드, 커밋 메시지) */
    public String mask(String text, MaskingReport report) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = withoutNul(text);
        for (Rule rule : RULES) {
            result = apply(rule, result, report);
        }
        return result;
    }

    /** .env 파일 내용이나 그것을 출력한 결과. 모든 값을 가린 뒤 일반 규칙도 적용한다. */
    public String maskEnvFile(String text, MaskingReport report) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return mask(apply(ENV_VALUE, withoutNul(text), report), report);
    }

    /** UTF-16 명령 출력에 섞이는 빈 글자. PostgreSQL이 저장하지 못하고, 글자 사이에 끼면 비밀값 규칙도 피해 간다. */
    private static String withoutNul(String text) {
        return text.indexOf(0) < 0 ? text : text.replace(String.valueOf((char) 0), "");
    }

    /**
     * 다른 곳에서 이미 가린 비밀값이 이 텍스트에 그대로 남아 있으면 지운다.
     * 예: .env의 값이 명령 결과 요약({@code exit 0 · DB_PASSWORD=...})이나 나중의 curl 명령에 다시 나온 경우.
     */
    public String scrubKnown(String text, Pattern knownValues, MaskingReport report) {
        if (text == null || text.isEmpty() || knownValues == null) {
            return text;
        }
        Matcher m = knownValues.matcher(text);
        int count = 0;
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement("[MASKED:" + KNOWN_SECRET + "]"));
            count++;
        }
        if (count == 0) {
            return text;
        }
        m.appendTail(out);
        report.add(KNOWN_SECRET, count);
        return out.toString();
    }

    /** 기억한 사람 이름을 낱말 단위로 지운다 (다른 낱말의 일부는 건드리지 않는다) */
    public String scrubIdentities(String text, Pattern identities, MaskingReport report) {
        if (text == null || text.isEmpty() || identities == null) {
            return text;
        }
        Matcher m = identities.matcher(text);
        int count = 0;
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            m.appendReplacement(out, "[USER]");
            count++;
        }
        if (count == 0) {
            return text;
        }
        m.appendTail(out);
        report.add("IDENTITY", count);
        return out.toString();
    }

    private static String apply(Rule rule, String text, MaskingReport report) {
        Matcher m = rule.pattern().matcher(text);
        if (!m.find()) {
            return text;
        }
        boolean hasSecretGroup = rule.pattern().pattern().contains("(?<" + SECRET_GROUP + ">");
        StringBuilder out = new StringBuilder(text.length());
        int last = 0;
        int count = 0;
        do {
            int start = hasSecretGroup ? m.start(SECRET_GROUP) : m.start();
            int end = hasSecretGroup ? m.end(SECRET_GROUP) : m.end();
            if (start < 0 || start < last) {
                continue;
            }
            out.append(text, last, start).append(rule.replacement());
            String found = text.substring(start, end);
            if (rule.type().equals("HOME_PATH")) {
                for (String token : found.split("\\s+")) {
                    report.rememberIdentity(token); // ls 출력이면 "소유자 그룹" 두 단어
                }
            } else if (rule.type().equals("EMAIL")) {
                report.rememberIdentity(found.substring(0, found.indexOf('@')));
            } else if (!NOT_REMEMBERED.contains(rule.type())) {
                report.remember(found);
            }
            last = end;
            count++;
        } while (m.find());
        out.append(text, last, text.length());
        report.add(rule.type(), count);
        return out.toString();
    }
}
