package dev.runfilm.ingest.git.route;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 라우트 파서가 공통으로 쓰는 가벼운 소스 스캐너.
 * 정식 파서가 아니라, 주석·문자열 때문에 생기는 오탐을 막을 정도만 한다.
 */
final class SourceScanner {

    enum Syntax {
        /** Java, Kotlin: //, /* *&#47;, "...", '...', """...""" */
        C_LIKE,
        /** Python: #, '...', "...", '''...''', """...""" */
        PYTHON
    }

    /**
     * @param text   주석만 공백으로 바꾼 소스. 문자열 값을 읽을 때 쓴다.
     * @param masked 주석과 문자열 내용까지 공백으로 바꾼 소스. 어노테이션·괄호 위치를 찾을 때 쓴다.
     *               두 문자열은 원본과 길이가 같아서 인덱스를 그대로 공유한다.
     */
    record Scanned(String text, String masked) {
    }

    private static final Pattern STRING_LITERAL =
            Pattern.compile("^[rRbBuUfF]{0,2}([\"'])((?:\\\\.|(?!\\1).)*)\\1$", Pattern.DOTALL);
    private static final Pattern NAMED_ARG =
            Pattern.compile("^([A-Za-z_]\\w*)\\s*=(?!=)\\s*(.*)$", Pattern.DOTALL);
    private static final Pattern KOTLIN_ARRAY_OF =
            Pattern.compile("^arrayOf\\s*\\((.*)\\)$", Pattern.DOTALL);

    private SourceScanner() {
    }

    static Scanned scan(String source, Syntax syntax) {
        char[] text = source.toCharArray();
        char[] masked = source.toCharArray();
        int n = text.length;
        int i = 0;
        while (i < n) {
            char c = text[i];
            boolean lineComment = syntax == Syntax.C_LIKE
                    ? c == '/' && i + 1 < n && text[i + 1] == '/'
                    : c == '#';
            if (lineComment) {
                int end = source.indexOf('\n', i);
                end = end < 0 ? n : end;
                blank(text, i, end);
                blank(masked, i, end);
                i = end;
                continue;
            }
            if (syntax == Syntax.C_LIKE && c == '/' && i + 1 < n && text[i + 1] == '*') {
                int end = source.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                blank(text, i, end);
                blank(masked, i, end);
                i = end;
                continue;
            }
            if (c == '"' || c == '\'') {
                boolean tripleAllowed = syntax == Syntax.PYTHON || c == '"';
                boolean triple = tripleAllowed && i + 2 < n && text[i + 1] == c && text[i + 2] == c;
                int contentStart;
                int end;
                int contentEnd;
                if (triple) {
                    contentStart = i + 3;
                    int close = source.indexOf(String.valueOf(c).repeat(3), contentStart);
                    end = close < 0 ? n : close + 3;
                    contentEnd = close < 0 ? n : close;
                } else {
                    contentStart = i + 1;
                    end = findQuoteEnd(text, contentStart, c);
                    contentEnd = end > contentStart && end <= n && text[end - 1] == c ? end - 1 : end;
                }
                blank(masked, contentStart, contentEnd);
                i = end;
                continue;
            }
            i++;
        }
        return new Scanned(new String(text), new String(masked));
    }

    /** {@code openParen} 위치의 '(' 와 짝이 맞는 ')' 바로 다음 인덱스. 짝이 없으면 -1. */
    static int matchParen(String masked, int openParen) {
        int depth = 0;
        for (int i = openParen; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            }
        }
        return -1;
    }

    static int skipWhitespace(String s, int from) {
        int i = from;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** 괄호 안 인자 목록을 최상위 쉼표 기준으로 나눈다. */
    static List<String> splitArguments(String args, Syntax syntax) {
        String masked = scan(args, syntax).masked();
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == ',' && depth == 0) {
                addIfNotBlank(parts, args.substring(start, i));
                start = i + 1;
            }
        }
        addIfNotBlank(parts, args.substring(start));
        return parts;
    }

    /** {@code name = value} 형태의 인자. 위치 인자면 null. */
    static NamedArgument namedArgument(String argument) {
        Matcher m = NAMED_ARG.matcher(argument.trim());
        return m.matches() ? new NamedArgument(m.group(1), m.group(2).trim()) : null;
    }

    record NamedArgument(String name, String value) {
    }

    /** 문자열 하나 또는 배열({...}, [...], arrayOf(...))을 문자열 목록으로 바꾼다. */
    static List<String> stringValues(String expression, Syntax syntax) {
        String expr = expression.trim();
        String inner = null;
        if ((expr.startsWith("{") && expr.endsWith("}")) || (expr.startsWith("[") && expr.endsWith("]"))) {
            inner = expr.substring(1, expr.length() - 1);
        } else {
            Matcher m = KOTLIN_ARRAY_OF.matcher(expr);
            if (m.matches()) {
                inner = m.group(1);
            }
        }
        if (inner == null) {
            return List.of(stringValue(expr));
        }
        return splitArguments(inner, syntax).stream().map(SourceScanner::stringValue).toList();
    }

    /** 문자열 리터럴이면 그 값, 아니면 값을 알 수 없다는 뜻으로 {@code ${표현식}}. */
    static String stringValue(String expression) {
        String expr = expression.trim();
        Matcher m = STRING_LITERAL.matcher(expr);
        if (m.matches()) {
            return m.group(2).replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\");
        }
        return "${" + expr + "}";
    }

    static String joinPath(String prefix, String path) {
        String joined = (prefix == null ? "" : prefix) + "/" + (path == null ? "" : path);
        joined = joined.replaceAll("/{2,}", "/");
        if (!joined.startsWith("/")) {
            joined = "/" + joined;
        }
        if (joined.length() > 1 && joined.endsWith("/")) {
            joined = joined.substring(0, joined.length() - 1);
        }
        return joined;
    }

    private static int findQuoteEnd(char[] text, int from, char quote) {
        int j = from;
        while (j < text.length) {
            char c = text[j];
            if (c == '\\') {
                j += 2;
            } else if (c == quote) {
                return j + 1;
            } else if (c == '\n') {
                return j; // 닫히지 않은 리터럴: 줄 끝에서 멈춘다
            } else {
                j++;
            }
        }
        return text.length;
    }

    private static void blank(char[] chars, int from, int to) {
        for (int i = from; i < to && i < chars.length; i++) {
            if (chars[i] != '\n') {
                chars[i] = ' ';
            }
        }
    }

    private static void addIfNotBlank(List<String> parts, String part) {
        if (!part.isBlank()) {
            parts.add(part.trim());
        }
    }
}
