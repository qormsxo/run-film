-- 올린 사람이 AI 요약에 동의했나. 동의하지 않은 필름의 글은 AI에 보내지 않는다.
ALTER TABLE film ADD COLUMN ai_summary BOOLEAN NOT NULL DEFAULT FALSE;
