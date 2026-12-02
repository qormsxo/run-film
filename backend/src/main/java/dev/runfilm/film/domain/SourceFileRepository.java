package dev.runfilm.film.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SourceFileRepository {

    private final JdbcClient jdbc;

    public SourceFileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long filmId, SourceFile.SourceKind kind, String originalName, long sizeBytes, String sha256,
                       String storageKey, String location) {
        jdbc.sql("""
                        INSERT INTO source_file (film_id, kind, original_name, size_bytes, sha256, storage_key, location)
                        VALUES (:filmId, :kind, :name, :size, :sha, :key, :location)
                        """)
                .param("filmId", filmId)
                .param("kind", kind.name())
                .param("name", originalName)
                .param("size", sizeBytes)
                .param("sha", sha256)
                .param("key", storageKey)
                .param("location", location)
                .update();
    }

    public List<SourceFile> findByFilm(long filmId) {
        return jdbc.sql("SELECT * FROM source_file WHERE film_id = :filmId ORDER BY id")
                .param("filmId", filmId)
                .query(SourceFileRepository::map)
                .list();
    }

    public void markParsed(long id) {
        jdbc.sql("UPDATE source_file SET parse_status = 'PARSED', parse_error = NULL WHERE id = :id")
                .param("id", id)
                .update();
    }

    public void markFailed(long id, String error) {
        jdbc.sql("UPDATE source_file SET parse_status = 'FAILED', parse_error = :error WHERE id = :id")
                .param("error", error)
                .param("id", id)
                .update();
    }

    /** 분석이 끝나 원본 파일을 지운 뒤 */
    public void clearStorageKeys(long filmId) {
        jdbc.sql("UPDATE source_file SET storage_key = NULL WHERE film_id = :filmId")
                .param("filmId", filmId)
                .update();
    }

    private static SourceFile map(ResultSet rs, int row) throws SQLException {
        return new SourceFile(
                rs.getLong("id"),
                rs.getLong("film_id"),
                SourceFile.SourceKind.valueOf(rs.getString("kind")),
                rs.getString("original_name"),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                rs.getString("storage_key"),
                rs.getString("location"));
    }
}
