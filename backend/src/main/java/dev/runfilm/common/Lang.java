package dev.runfilm.common;

/** 필름에 AI가 쓰는 문장의 언어. 올린 화면의 언어를 따른다. */
public enum Lang {
    KO, EN;

    /** "en"이면 영어, 그 밖에는 한국어 */
    public static Lang from(String code) {
        return code != null && code.strip().equalsIgnoreCase("en") ? EN : KO;
    }

    public String code() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
