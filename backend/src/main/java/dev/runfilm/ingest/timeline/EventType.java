package dev.runfilm.ingest.timeline;

/** docs/PLAN.md 4장 event.type 과 같은 목록 */
public enum EventType {
    USER_PROMPT,
    /** AI의 질문에 사용자가 고른 답, 계획 승인·반려 */
    USER_ANSWER,
    ASSISTANT_MESSAGE,
    TOOL_CALL,
    TOOL_RESULT,
    FILE_WRITE,
    FILE_EDIT,
    COMMAND_RUN,
    COMMIT
}
