package dev.runfilm.film.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;

import dev.runfilm.common.Lang;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class FilmRepository {

    private static final String COLUMNS =
            "id, slug, title, description, edit_token_hash, visibility, status, started_at, ended_at, stats::text AS stats, created_at";

    private final JdbcClient jdbc;

    public FilmRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws org.springframework.dao.DuplicateKeyException slug가 겹치면 */
    public long insert(String slug, String title, String description, String editTokenHash,
                       boolean aiSummary, Lang lang) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO film (slug, title, description, edit_token_hash, ai_summary, lang, status)
                        VALUES (:slug, :title, :description, :hash, :aiSummary, :lang, 'ANALYZING')
                        """)
                .param("slug", slug)
                .param("title", title)
                .param("description", description)
                .param("hash", editTokenHash)
                .param("aiSummary", aiSummary)
                .param("lang", lang.code())
                .update(keys, "id");
        return keys.getKeyAs(Long.class);
    }

    /** 올린 사람이 AI 요약에 동의했나 */
    public boolean aiSummaryRequested(long id) {
        return jdbc.sql("SELECT ai_summary FROM film WHERE id = :id").param("id", id).query(Boolean.class).single();
    }

    public Lang language(long id) {
        return Lang.from(jdbc.sql("SELECT lang FROM film WHERE id = :id").param("id", id).query(String.class).single());
    }

    public Optional<Film> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM film WHERE id = :id")
                .param("id", id)
                .query(FilmRepository::map)
                .optional();
    }

    public Optional<Film> findBySlug(String slug) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM film WHERE slug = :slug")
                .param("slug", slug)
                .query(FilmRepository::map)
                .optional();
    }

    /** 관련 행(업로드 기록, 작업, 결과)도 함께 지워진다 (ON DELETE CASCADE) */
    public void delete(long id) {
        jdbc.sql("DELETE FROM film WHERE id = :id").param("id", id).update();
    }

    public void markStatus(long id, Film.FilmStatus status) {
        jdbc.sql("UPDATE film SET status = :status, updated_at = now() WHERE id = :id")
                .param("status", status.name())
                .param("id", id)
                .update();
    }

    public void markReady(long id, Instant startedAt, Instant endedAt, String statsJson) {
        jdbc.sql("""
                        UPDATE film
                           SET status = 'READY', started_at = :startedAt, ended_at = :endedAt,
                               stats = CAST(:stats AS jsonb), updated_at = now()
                         WHERE id = :id
                        """)
                .param("startedAt", Sql.ts(startedAt))
                .param("endedAt", Sql.ts(endedAt))
                .param("stats", statsJson)
                .param("id", id)
                .update();
    }

    private static Film map(ResultSet rs, int row) throws SQLException {
        return new Film(
                rs.getLong("id"),
                rs.getString("slug"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("edit_token_hash"),
                Film.Visibility.valueOf(rs.getString("visibility")),
                Film.FilmStatus.valueOf(rs.getString("status")),
                Sql.instant(rs, "started_at"),
                Sql.instant(rs, "ended_at"),
                rs.getString("stats"),
                Sql.instant(rs, "created_at"));
    }
}
