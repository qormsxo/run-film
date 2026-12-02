-- 필름, 업로드 원본, 분석 작업, 분석 결과(타임라인·커밋·하이라이트)
-- 분석 결과 테이블은 재분석할 때 필름 단위로 지우고 다시 넣는다 (ON DELETE CASCADE).

CREATE TABLE film (
    id              BIGSERIAL PRIMARY KEY,
    slug            VARCHAR(16)  NOT NULL UNIQUE,
    title           VARCHAR(100) NOT NULL,
    description     TEXT,
    edit_token_hash CHAR(64)     NOT NULL,           -- SHA-256(편집 토큰) hex. 토큰 원문은 저장하지 않는다
    visibility      VARCHAR(16)  NOT NULL DEFAULT 'UNLISTED',
    status          VARCHAR(16)  NOT NULL,           -- ANALYZING, READY, FAILED
    started_at      TIMESTAMPTZ,                     -- 타임라인 첫 이벤트
    ended_at        TIMESTAMPTZ,                     -- 타임라인 마지막 이벤트
    stats           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE source_file (
    id            BIGSERIAL PRIMARY KEY,
    film_id       BIGINT        NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    kind          VARCHAR(32)   NOT NULL,            -- CLAUDE_CODE_JSONL, GIT_BUNDLE, GIT_PATH
    original_name VARCHAR(255)  NOT NULL,
    size_bytes    BIGINT        NOT NULL,
    sha256        CHAR(64),
    storage_key   VARCHAR(512),                      -- 업로드 파일 위치. 분석 후 원본을 지우면 NULL
    location      VARCHAR(1024),                     -- GIT_PATH 일 때 서버의 저장소 경로
    parse_status  VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
    parse_error   TEXT,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX source_file_film_idx ON source_file (film_id);

CREATE TABLE analysis_job (
    id          BIGSERIAL PRIMARY KEY,
    film_id     BIGINT      NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    status      VARCHAR(16) NOT NULL,                -- QUEUED, RUNNING, SUCCEEDED, FAILED
    step        VARCHAR(32),
    progress    INT         NOT NULL DEFAULT 0,
    error       TEXT,
    attempts    INT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at  TIMESTAMPTZ,
    finished_at TIMESTAMPTZ
);
CREATE INDEX analysis_job_film_idx ON analysis_job (film_id);
CREATE INDEX analysis_job_unfinished_idx ON analysis_job (status) WHERE status IN ('QUEUED', 'RUNNING');

CREATE TABLE timeline_event (
    id          BIGSERIAL PRIMARY KEY,
    film_id     BIGINT        NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    seq         INT           NOT NULL,              -- 타임라인 순서 (하이라이트의 근거 인덱스와 같다)
    occurred_at TIMESTAMPTZ   NOT NULL,
    source      VARCHAR(16)   NOT NULL,              -- SESSION, GIT
    type        VARCHAR(32)   NOT NULL,
    session_id  VARCHAR(128),
    summary     VARCHAR(300)  NOT NULL,
    file_path   VARCHAR(1024),
    payload     JSONB         NOT NULL,              -- 마스킹이 끝난 상세 값
    UNIQUE (film_id, seq)
);
CREATE INDEX timeline_event_time_idx ON timeline_event (film_id, occurred_at, seq);
CREATE INDEX timeline_event_type_idx ON timeline_event (film_id, type);

CREATE TABLE git_commit (
    id             BIGSERIAL PRIMARY KEY,
    film_id        BIGINT       NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    sha            CHAR(40)     NOT NULL,
    parent_shas    JSONB        NOT NULL,
    author_name    VARCHAR(255),
    authored_at    TIMESTAMPTZ,
    committed_at   TIMESTAMPTZ  NOT NULL,
    message        TEXT         NOT NULL,
    insertions     INT          NOT NULL,
    deletions      INT          NOT NULL,
    files_changed  INT          NOT NULL,
    new_routes     JSONB        NOT NULL,
    removed_routes JSONB        NOT NULL,
    UNIQUE (film_id, sha)
);

CREATE TABLE commit_file (
    id              BIGSERIAL PRIMARY KEY,
    commit_id       BIGINT        NOT NULL REFERENCES git_commit (id) ON DELETE CASCADE,
    change_type     VARCHAR(16)   NOT NULL,
    path            VARCHAR(1024) NOT NULL,
    old_path        VARCHAR(1024),
    insertions      INT           NOT NULL,
    deletions       INT           NOT NULL,
    is_binary       BOOLEAN       NOT NULL,
    patch           TEXT,
    patch_truncated BOOLEAN       NOT NULL
);
CREATE INDEX commit_file_commit_idx ON commit_file (commit_id);

CREATE TABLE highlight (
    id               BIGSERIAL PRIMARY KEY,
    film_id          BIGINT       NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    kind             VARCHAR(32)  NOT NULL,
    occurred_at      TIMESTAMPTZ  NOT NULL,
    title            VARCHAR(100) NOT NULL,
    description      VARCHAR(300) NOT NULL,
    author_note      VARCHAR(300),
    score            NUMERIC(8, 2) NOT NULL,
    duration_seconds INT          NOT NULL,
    offset_seconds   INT          NOT NULL,
    display_order    INT          NOT NULL,
    trigger_seq      INT          NOT NULL,
    pinned           BOOLEAN      NOT NULL DEFAULT FALSE,
    hidden           BOOLEAN      NOT NULL DEFAULT FALSE,
    diff             JSONB        NOT NULL,
    details          JSONB        NOT NULL
);
CREATE INDEX highlight_film_idx ON highlight (film_id, display_order);

CREATE TABLE highlight_event (
    highlight_id BIGINT      NOT NULL REFERENCES highlight (id) ON DELETE CASCADE,
    event_seq    INT         NOT NULL,
    role         VARCHAR(16) NOT NULL,               -- TRIGGER, CONTEXT
    PRIMARY KEY (highlight_id, event_seq)
);
