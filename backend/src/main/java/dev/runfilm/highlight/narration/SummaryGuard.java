package dev.runfilm.highlight.narration;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.runfilm.common.Lang;

/**
 * AI 요약이 원문에 없는 이름이나 숫자를 지어냈는지 확인한다. 하나라도 있으면 그 요약은 버린다.
 * 말뜻을 잘못 옮긴 것까지는 잡지 못하므로 화면에서 원문을 함께 볼 수 있게 한다.
 */
final class SummaryGuard {

    static final int MAX_CHARS = 200;

    /** 파일 이름, 코드 이름, 영어 낱말, 숫자 */
    private static final Pattern ASCII_TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_./-]*");
    private static final Pattern HANGUL = Pattern.compile("[가-힣]");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z]");
    /** 숫자, 경로나 파일 이름, camelCase, 두 글자 이상 대문자 */
    private static final Pattern CODE_LIKE = Pattern.compile("[0-9]|[A-Za-z][._/][A-Za-z]|[a-z][A-Z]|[A-Z]{2,}");
    private static final Set<String> ALWAYS_ALLOWED = Set.of("ai");

    private SummaryGuard() {
    }

    /** @return 써도 되는 요약. 쓸 수 없으면 null. */
    static String accept(String summary, String source) {
        String text = phrase(summary, source, MAX_CHARS);
        return text != null && endsWithNoun(text) ? text : null;
    }

    static String accept(String summary, String source, Lang lang) {
        return lang == Lang.EN ? english(summary, source, MAX_CHARS) : accept(summary, source);
    }

    static String phrase(String summary, String source, int maxChars, Lang lang) {
        return lang == Lang.EN ? english(summary, source, maxChars) : phrase(summary, source, maxChars);
    }

    /**
     * 영어 문장은 원문이 한국어일 수 있어 낱말마다 대조할 수 없다.
     * 숫자와 코드 이름처럼 생긴 낱말(파일 이름, camelCase, 약자)만 원문에 있는지 본다.
     */
    private static String english(String summary, String source, int maxChars) {
        String text = tidy(summary, source, maxChars);
        if (text == null || !LATIN.matcher(text).find() || HANGUL.matcher(text).find() || HAN.matcher(text).find()) {
            return null;
        }
        String lowerSource = source.toLowerCase(Locale.ROOT);
        Matcher matcher = ASCII_TOKEN.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group().replaceAll("[._/-]+$", "");
            String token = raw.toLowerCase(Locale.ROOT);
            if (CODE_LIKE.matcher(raw).find() && !ALWAYS_ALLOWED.contains(token) && !containsToken(lowerSource, token)) {
                return null;
            }
        }
        return text;
    }

    private static String tidy(String summary, String source, int maxChars) {
        if (summary == null || source.isBlank()) {
            return null;
        }
        String text = summary.replaceAll("\\s+", " ").strip().replaceAll("^[\"“']|[\"”']$", "").replaceAll("(?<!\\.)\\.$", "");
        return text.isEmpty() || text.length() > maxChars ? null : text;
    }

    /** 끝맺음은 보지 않는 검사 (제목용) */
    static String phrase(String summary, String source, int maxChars) {
        String text = tidy(summary, source, maxChars);
        if (text == null || !HANGUL.matcher(text).find() || HAN.matcher(text).find()) {
            return null;
        }
        String lowerSource = source.toLowerCase(Locale.ROOT);
        Matcher matcher = ASCII_TOKEN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group().replaceAll("[._/-]+$", "").toLowerCase(Locale.ROOT);
            if (!ALWAYS_ALLOWED.contains(token) && !containsToken(lowerSource, token)) {
                return null;
            }
        }
        return text;
    }

    /** "~함", "~됨", "~물음"처럼 끝나야 한다. 중간에 끊겼거나 시킨 형식을 따르지 않은 요약을 거른다. */
    private static boolean endsWithNoun(String text) {
        String end = text.replaceAll("[.]+$", "");
        char last = end.isEmpty() ? ' ' : end.charAt(end.length() - 1);
        return last >= '가' && last <= '힣' && (last - '가') % 28 == 16;   // 받침 ㅁ
    }

    /** "12"가 원문의 "512" 안에 있다고 통과하지 않게, 앞뒤가 다른 글자인지 본다 */
    private static boolean containsToken(String source, String token) {
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(token) + "(?![a-z0-9])").matcher(source).find();
    }
}
