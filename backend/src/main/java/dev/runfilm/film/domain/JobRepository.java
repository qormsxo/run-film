package dev.runfilm.film.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JobRepository {

    private final JdbcClient jdbc;

    public JobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insertQueued(long filmId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO analysis_job (film_id, status, step) VALUES (:filmId, 'QUEUED', 'QUEUED')")
                .param("filmId", filmId)
                .update(keys, "id");
        return keys.getKeyAs(Long.class);
    }

    public Optional<AnalysisJob> find(long id) {
        return jdbc.sql("SELECT * FROM analysis_job WHERE id = :id")
                .param("id", id)
                .query(JobRepository::map)
                .optional();
    }

    /**
     * QUEUED 작업을 RUNNING으로 바꾼다. 같은 작업이 두 번 실행되지 않도록 조건부 UPDATE로 한 번만 성공한다.
     *
     * @return 이번 호출이 작업을 가져왔으면 true
     */
    public boolean claim(long id) {
        int updated = jdbc.sql("""
                        UPDATE analysis_job
                           SET status = 'RUNNING', step = 'STARTING', progress = 0, error = NULL,
                               attempts = attempts + 1, started_at = now(), finished_at = NULL
                         WHERE id = :id AND status = 'QUEUED'
                        """)
                .param("id", id)
                .update();
        return updated == 1;
    }

    public void progress(long id, String step, int progress) {
        jdbc.sql("UPDATE analysis_job SET step = :step, progress = :progress WHERE id = :id AND status = 'RUNNING'")
                .param("step", step)
                .param("progress", progress)
                .param("id", id)
                .update();
    }

    public void markSucceeded(long id) {
        jdbc.sql("""
                        UPDATE analysis_job
                           SET status = 'SUCCEEDED', step = 'DONE', progress = 100, finished_at = now()
                         WHERE id = :id
                        """)
                .param("id", id)
                .update();
    }

    public void markFailed(long id, String error) {
        jdbc.sql("UPDATE analysis_job SET status = 'FAILED', error = :error, finished_at = now() WHERE id = :id")
                .param("error", error)
                .param("id", id)
                .update();
    }

    /** 서버가 꺼져서 끝나지 못한 작업 */
    public List<Long> findUnfinishedIds() {
        return jdbc.sql("SELECT id FROM analysis_job WHERE status IN ('QUEUED', 'RUNNING') ORDER BY id")
                .query(Long.class)
                .list();
    }

    /** 실행 중에 서버가 꺼진 작업을 다시 대기 상태로 */
    public void requeueIfRunning(long id) {
        jdbc.sql("UPDATE analysis_job SET status = 'QUEUED', step = 'QUEUED' WHERE id = :id AND status = 'RUNNING'")
                .param("id", id)
                .update();
    }

    private static AnalysisJob map(ResultSet rs, int row) throws SQLException {
        return new AnalysisJob(
                rs.getLong("id"),
                rs.getLong("film_id"),
                AnalysisJob.JobStatus.valueOf(rs.getString("status")),
                rs.getString("step"),
                rs.getInt("progress"),
                rs.getString("error"),
                rs.getInt("attempts"),
                Sql.instant(rs, "created_at"),
                Sql.instant(rs, "started_at"),
                Sql.instant(rs, "finished_at"));
    }
}
