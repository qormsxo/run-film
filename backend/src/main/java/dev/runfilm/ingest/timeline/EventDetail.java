package dev.runfilm.ingest.timeline;

import java.util.Map;
import java.util.Objects;

import dev.runfilm.ingest.git.GitCommit;

/** 이벤트 출처별 상세 정보. 하이라이트 탐지기는 패턴 매칭으로 꺼내 쓴다. */
public sealed interface EventDetail permits EventDetail.Session, EventDetail.Commit {

    /** 세션 로그 이벤트의 상세. 파서가 원본에서 필요한 값만 추려 담는다 (event.payload jsonb 로 저장). */
    record Session(Map<String, Object> attributes) implements EventDetail {
        public Session {
            attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        }
    }

    record Commit(GitCommit commit) implements EventDetail {
        public Commit {
            Objects.requireNonNull(commit, "commit");
        }
    }
}
