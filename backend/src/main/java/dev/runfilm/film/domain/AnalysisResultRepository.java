package dev.runfilm.film.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.runfilm.highlight.DiffSummary;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.git.GitFileChange;
import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.timeline.EventDetail;
import dev.runfilm.ingest.timeline.TimelineEvent;
import dev.runfilm.judgment.TurnLabel;
import dev.runfilm.judgment.TurnOutcome;
import dev.runfilm.judgment.UserTurn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 분석 결과(타임라인, 커밋, 사용자 턴, 하이라이트)를 저장하고 읽는다.
 *
 * <p>이벤트는 수만 건이 될 수 있어서 JDBC 배치로 넣는다 (드라이버의 reWriteBatchedInserts와 함께 쓰면 multi-row INSERT가 된다).
 * 커밋·하이라이트는 자식 행(commit_file, highlight_event)이 부모 id를 알아야 하므로
 * 시퀀스에서 id를 먼저 받아 두고 부모·자식 모두 배치로 넣는다.
 */
@Repository
public class AnalysisResultRepository {

    static final int BATCH_SIZE = 1000;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public AnalysisResultRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** 재분석에 대비해 필름의 이전 결과를 지운다 (자식 테이블은 CASCADE) */
    public void deleteResults(long filmId) {
        jdbc.update("DELETE FROM highlight WHERE film_id = ?", filmId);
        jdbc.update("DELETE FROM user_turn WHERE film_id = ?", filmId);
        jdbc.update("DELETE FROM git_commit WHERE film_id = ?", filmId);
        jdbc.update("DELETE FROM timeline_event WHERE film_id = ?", filmId);
    }

    /** 타임라인 인덱스를 seq로 저장한다 */
    public void insertEvents(long filmId, List<TimelineEvent> timeline) {
        jdbc.batchUpdate("""
                        INSERT INTO timeline_event
                            (film_id, seq, occurred_at, source, type, session_id, summary, file_path, payload)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                        """,
                range(timeline.size()), BATCH_SIZE, (ps, seq) -> {
                    TimelineEvent e = timeline.get(seq);
                    ps.setLong(1, filmId);
                    ps.setInt(2, seq);
                    ps.setObject(3, Sql.ts(e.occurredAt()));
                    ps.setString(4, e.source().name());
                    ps.setString(5, e.type().name());
                    ps.setString(6, e.sessionId());
                    ps.setString(7, e.summary());
                    ps.setString(8, e.filePath());
                    ps.setString(9, json.writeValueAsString(payload(e)));
                });
    }

    public void insertCommits(long filmId, List<GitCommit> commits) {
        if (commits.isEmpty()) {
            return;
        }
        List<Long> ids = nextIds("git_commit_id_seq", commits.size());
        List<Integer> indexes = range(commits.size());
        jdbc.batchUpdate("""
                        INSERT INTO git_commit
                            (id, film_id, sha, parent_shas, author_name, authored_at, committed_at, message,
                             insertions, deletions, files_changed, new_routes, removed_routes)
                        VALUES (?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
                        """,
                indexes, BATCH_SIZE, (ps, i) -> {
                    GitCommit c = commits.get(i);
                    ps.setLong(1, ids.get(i));
                    ps.setLong(2, filmId);
                    ps.setString(3, c.sha());
                    ps.setString(4, json.writeValueAsString(c.parentShas()));
                    ps.setString(5, c.authorName());
                    ps.setObject(6, Sql.ts(c.authoredAt()));
                    ps.setObject(7, Sql.ts(c.committedAt()));
                    ps.setString(8, c.message());
                    ps.setInt(9, c.insertions());
                    ps.setInt(10, c.deletions());
                    ps.setInt(11, c.files().size());
                    ps.setString(12, json.writeValueAsString(routeKeys(c.newRoutes())));
                    ps.setString(13, json.writeValueAsString(routeKeys(c.removedRoutes())));
                });

        record FileRow(long commitId, GitFileChange file) {
        }
        List<FileRow> files = new ArrayList<>();
        for (int i = 0; i < commits.size(); i++) {
            for (GitFileChange file : commits.get(i).files()) {
                files.add(new FileRow(ids.get(i), file));
            }
        }
        jdbc.batchUpdate("""
                        INSERT INTO commit_file
                            (commit_id, change_type, path, old_path, insertions, deletions, is_binary, patch, patch_truncated)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                files, BATCH_SIZE, (ps, row) -> {
                    GitFileChange f = row.file();
                    ps.setLong(1, row.commitId());
                    ps.setString(2, f.changeType().name());
                    ps.setString(3, f.path());
                    ps.setString(4, f.oldPath());
                    ps.setInt(5, f.insertions());
                    ps.setInt(6, f.deletions());
                    ps.setBoolean(7, f.binary());
                    ps.setString(8, f.patch());
                    ps.setBoolean(9, f.patchTruncated());
                });
    }

    public void insertHighlights(long filmId, List<Highlight> highlights) {
        if (highlights.isEmpty()) {
            return;
        }
        List<Long> ids = nextIds("highlight_id_seq", highlights.size());
        jdbc.batchUpdate("""
                        INSERT INTO highlight
                            (id, film_id, kind, occurred_at, title, description, score, duration_seconds,
                             offset_seconds, display_order, trigger_seq, diff, details)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
                        """,
                range(highlights.size()), BATCH_SIZE, (ps, i) -> {
                    Highlight h = highlights.get(i);
                    ps.setLong(1, ids.get(i));
                    ps.setLong(2, filmId);
                    ps.setString(3, h.kind().name());
                    ps.setObject(4, Sql.ts(h.occurredAt()));
                    ps.setString(5, h.title());
                    ps.setString(6, h.description());
                    ps.setDouble(7, h.score());
                    ps.setInt(8, h.durationSeconds());
                    ps.setInt(9, h.offsetSeconds());
                    ps.setInt(10, i);
                    ps.setInt(11, h.triggerIndex());
                    ps.setString(12, json.writeValueAsString(diffJson(h.diff())));
                    ps.setString(13, json.writeValueAsString(h.details()));
                });

        record EvidenceRow(long highlightId, int seq, String role) {
        }
        List<EvidenceRow> evidence = new ArrayList<>();
        for (int i = 0; i < highlights.size(); i++) {
            Highlight h = highlights.get(i);
            for (int seq : h.evidenceIndexes()) {
                evidence.add(new EvidenceRow(ids.get(i), seq, seq == h.triggerIndex() ? "TRIGGER" : "CONTEXT"));
            }
        }
        jdbc.batchUpdate("INSERT INTO highlight_event (highlight_id, event_seq, role) VALUES (?, ?, ?)",
                evidence, BATCH_SIZE, (ps, row) -> {
                    ps.setLong(1, row.highlightId());
                    ps.setInt(2, row.seq());
                    ps.setString(3, row.role());
                });
    }

    public void insertTurns(long filmId, List<UserTurn> turns, Map<Integer, TurnOutcome> outcomes) {
        jdbc.batchUpdate("""
                        INSERT INTO user_turn
                            (film_id, turn_index, prompt_seq, occurred_at, kind, primary_type, primary_subtype, approval,
                             text, pasted_text, labels, signals, saw_seqs, result_seqs, outcome)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb),
                                CAST(? AS jsonb), CAST(? AS jsonb))
                        """,
                turns, BATCH_SIZE, (ps, t) -> {
                    TurnLabel primary = t.primary();
                    TurnOutcome outcome = outcomes.get(t.index());
                    ps.setLong(1, filmId);
                    ps.setInt(2, t.index());
                    ps.setInt(3, t.promptIndex());
                    ps.setObject(4, Sql.ts(t.occurredAt()));
                    ps.setString(5, t.kind().name());
                    ps.setString(6, primary.type().name());
                    ps.setString(7, primary.subtype());
                    ps.setBoolean(8, t.approval());
                    ps.setString(9, t.text());
                    ps.setString(10, t.pastedText().isEmpty() ? null : t.pastedText());
                    ps.setString(11, json.writeValueAsString(t.labels().stream().map(AnalysisResultRepository::labelJson).toList()));
                    ps.setString(12, json.writeValueAsString(t.signals().stream().map(Enum::name).sorted().toList()));
                    ps.setString(13, json.writeValueAsString(t.sawIndexes()));
                    ps.setString(14, json.writeValueAsString(t.resultIndexes()));
                    ps.setString(15, json.writeValueAsString(outcome == null ? Map.of() : outcome.toJson()));
                });
    }

    private static Map<String, Object> labelJson(TurnLabel label) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", label.type().name());
        map.put("subtype", label.subtype());
        map.put("phrase", label.matchedPhrase());
        map.put("confidence", label.confidence());
        return map;
    }

    /** 공개 화면의 "전체 흐름" 목록용. 하이라이트로 뽑힌 턴인지 함께 돌려준다. */
    public List<StoredTurn> findTurns(long filmId) {
        return jdbc.query("""
                        SELECT t.turn_index, t.occurred_at, t.kind, t.primary_type, t.primary_subtype, t.approval,
                               t.text, t.pasted_text IS NOT NULL AS pasted, t.labels::text AS labels,
                               EXISTS (SELECT 1 FROM highlight h
                                        WHERE h.film_id = t.film_id AND h.trigger_seq = t.prompt_seq
                                          AND h.hidden = FALSE) AS highlighted
                          FROM user_turn t
                         WHERE t.film_id = ?
                         ORDER BY t.turn_index
                        """,
                (rs, row) -> new StoredTurn(
                        rs.getInt("turn_index"),
                        Sql.instant(rs, "occurred_at"),
                        rs.getString("kind"),
                        rs.getString("primary_type"),
                        rs.getString("primary_subtype"),
                        rs.getBoolean("approval"),
                        rs.getString("text"),
                        rs.getBoolean("pasted"),
                        rs.getString("labels"),
                        rs.getBoolean("highlighted")),
                filmId);
    }

    public record StoredTurn(int index, Instant occurredAt, String kind, String primaryType, String primarySubtype,
                             boolean approval, String text, boolean pasted, String labelsJson, boolean highlighted) {
    }

    /** 공개 화면용: 숨기지 않은 하이라이트를 재생 순서대로 */
    public List<StoredHighlight> findVisibleHighlights(long filmId) {
        return jdbc.query("""
                        SELECT kind, occurred_at, title, description, author_note, duration_seconds, offset_seconds,
                               diff::text AS diff, details::text AS details
                          FROM highlight
                         WHERE film_id = ? AND hidden = FALSE
                         ORDER BY display_order
                        """,
                AnalysisResultRepository::mapHighlight, filmId);
    }

    public record StoredHighlight(String kind, Instant occurredAt, String title, String description, String authorNote,
                                  int durationSeconds, int offsetSeconds, String diffJson, String detailsJson) {
    }

    public int countEvents(long filmId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM timeline_event WHERE film_id = ?", Integer.class, filmId);
        return count == null ? 0 : count;
    }

    private static StoredHighlight mapHighlight(ResultSet rs, int row) throws SQLException {
        return new StoredHighlight(
                rs.getString("kind"),
                Sql.instant(rs, "occurred_at"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("author_note"),
                rs.getInt("duration_seconds"),
                rs.getInt("offset_seconds"),
                rs.getString("diff"),
                rs.getString("details"));
    }

    private static Object payload(TimelineEvent event) {
        if (event.detail() instanceof EventDetail.Commit commit) {
            GitCommit c = commit.commit();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sha", c.sha());
            payload.put("subject", c.subject());
            payload.put("insertions", c.insertions());
            payload.put("deletions", c.deletions());
            payload.put("filesChanged", c.files().size());
            payload.put("newRoutes", routeKeys(c.newRoutes()));
            return payload;
        }
        return ((EventDetail.Session) event.detail()).attributes();
    }

    private static Map<String, Object> diffJson(DiffSummary diff) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("text", diff.text());
        map.put("filesChanged", diff.filesChanged());
        map.put("insertions", diff.insertions());
        map.put("deletions", diff.deletions());
        map.put("approximate", diff.approximate());
        map.put("topFiles", diff.topFiles());
        map.put("excerpt", diff.excerpt());
        return map;
    }

    private static List<String> routeKeys(List<ApiRoute> routes) {
        return routes.stream().map(ApiRoute::key).toList();
    }

    private List<Long> nextIds(String sequence, int count) {
        return jdbc.queryForList("SELECT nextval(?::regclass) FROM generate_series(1, ?)", Long.class, sequence, count);
    }

    private static List<Integer> range(int size) {
        List<Integer> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            list.add(i);
        }
        return list;
    }
}
