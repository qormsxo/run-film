package dev.runfilm.judgment;

/** 키워드가 아니라 로그 구조에서 확실히 알 수 있는 신호. 분류에서 키워드보다 먼저 본다. */
public enum TurnSignal {
    /** 세션의 첫 사용자 메시지 */
    FIRST_IN_SESSION,
    /** 이 메시지 직전에 사용자가 AI 작업을 중단함 */
    INTERRUPTED_BEFORE,
    /** 이 메시지 직전에 사용자가 AI의 도구 실행(파일 쓰기, 명령 등)을 거부함 */
    TOOL_REJECTED,
    /** 직전 AI 작업에서 명령·테스트가 실패함 */
    AFTER_FAILURE,
    /** 직전 AI 응답이 질문이나 제안으로 끝남 ("~할까요?", "Want me to ...?") */
    AFTER_PROPOSAL,
    /** AI가 물은 선택지에 답함 */
    ANSWERED_QUESTION,
    /** AI의 질문에 답하지 않고 거부함 */
    QUESTION_DECLINED,
    /** AI가 낸 계획을 승인함 */
    PLAN_APPROVED,
    /** AI가 낸 계획을 반려함 */
    PLAN_REJECTED
}
