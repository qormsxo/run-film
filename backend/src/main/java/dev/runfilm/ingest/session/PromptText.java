package dev.runfilm.ingest.session;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 사용자 메시지를 "직접 쓴 글"과 "붙여 넣은 글"로 나눈다.
 *
 * <p>판단을 보여 주려면 사용자가 자기 말로 쓴 부분이 중요하다. 붙여 넣은 명세나 로그는 맥락으로만 쓴다.
 * Claude 데스크톱 앱은 붙여 넣은 글을 {@code <pasted_content ...>...</pasted_content ...>}로 감싸 기록한다.
 */
public record PromptText(String ownText, String pastedText, int pastedCount) {

    private static final Pattern PASTED = Pattern.compile(
            "<pasted_content\\b[^>]*>(.*?)</pasted_content\\b[^>]*>", Pattern.DOTALL);

    public static PromptText split(String text) {
        if (text == null) {
            return new PromptText("", "", 0);
        }
        Matcher m = PASTED.matcher(text);
        List<String> pasted = new ArrayList<>();
        StringBuilder own = new StringBuilder();
        int last = 0;
        while (m.find()) {
            own.append(text, last, m.start());
            pasted.add(m.group(1).strip());
            last = m.end();
        }
        own.append(text.substring(last));
        return new PromptText(own.toString().strip(), String.join("\n\n", pasted), pasted.size());
    }

    public boolean hasPasted() {
        return pastedCount > 0;
    }

    /** 이벤트 속성에 ownText, pastedText, pastedCount 를 넣는다. 붙여 넣은 글이 없으면 아무것도 넣지 않는다. */
    public void putInto(Map<String, Object> attributes, int maxChars) {
        if (!hasPasted()) {
            return;
        }
        attributes.put("ownText", cut(ownText, maxChars));
        attributes.put("pastedText", cut(pastedText, maxChars));
        attributes.put("pastedCount", pastedCount);
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
