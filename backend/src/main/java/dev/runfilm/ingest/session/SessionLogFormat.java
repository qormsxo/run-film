package dev.runfilm.ingest.session;

/** 읽을 수 있는 AI 코딩 도구의 세션 로그 형식 */
public enum SessionLogFormat {
    CLAUDE_CODE("Claude Code"),
    CURSOR("Cursor"),
    CODEX("Codex");

    private final String displayName;

    SessionLogFormat(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
