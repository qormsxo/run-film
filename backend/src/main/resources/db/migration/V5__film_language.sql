-- 필름에 AI가 쓰는 문장의 언어 (ko, en)
ALTER TABLE film ADD COLUMN lang VARCHAR(2) NOT NULL DEFAULT 'ko';
