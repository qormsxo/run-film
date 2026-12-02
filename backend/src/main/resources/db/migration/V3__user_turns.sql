-- 사용자 턴: 사용자 메시지(또는 AI 질문에 대한 답) 하나와 그 앞뒤 맥락. 필름의 주인공이다.
-- 하이라이트로 뽑히지 않은 턴도 "전체 흐름" 목록에 보여 주려고 모두 저장한다.
CREATE TABLE user_turn (
    id              BIGSERIAL PRIMARY KEY,
    film_id         BIGINT       NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    turn_index      INT          NOT NULL,
    prompt_seq      INT          NOT NULL,            -- 사용자 메시지 이벤트 (timeline_event.seq)
    occurred_at     TIMESTAMPTZ  NOT NULL,
    kind            VARCHAR(16)  NOT NULL,            -- PROMPT, ANSWER
    primary_type    VARCHAR(32)  NOT NULL,            -- REQUEST, CORRECTION, VERIFICATION, DECISION, DIRECTION_CHANGE
    primary_subtype VARCHAR(32),
    approval        BOOLEAN      NOT NULL DEFAULT FALSE, -- 제안에 동의만 한 메시지
    text            TEXT         NOT NULL,            -- 사용자가 직접 쓴 글 (마스킹 후)
    pasted_text     TEXT,                             -- 붙여 넣은 글 (마스킹 후)
    labels          JSONB        NOT NULL,            -- [{type, subtype, phrase, confidence}]
    signals         JSONB        NOT NULL,            -- ["INTERRUPTED_BEFORE", ...]
    saw_seqs        JSONB        NOT NULL,            -- 사용자가 직전에 본 AI 출력 이벤트
    result_seqs     JSONB        NOT NULL,            -- 다음 턴 전까지의 AI 작업 이벤트
    outcome         JSONB        NOT NULL,            -- 바뀐 것: 파일, 테스트 전후, 커밋
    UNIQUE (film_id, turn_index)
);

-- Cursor·Codex 로그도 받는다
COMMENT ON COLUMN source_file.kind IS 'CLAUDE_CODE_JSONL, CURSOR_JSONL, CODEX_JSONL, GIT_BUNDLE, GIT_PATH';
