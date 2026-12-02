package dev.runfilm.ingest.timeline;

public enum EventSource {
    /** AI 에이전트 세션 로그 (Claude Code JSONL 등) */
    SESSION,
    /** git 커밋 기록 */
    GIT
}
