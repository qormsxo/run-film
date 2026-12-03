package dev.runfilm.film.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import dev.runfilm.TestcontainersConfiguration;
import dev.runfilm.analysis.AnalysisJobRunner;
import dev.runfilm.analysis.AnalysisService;
import dev.runfilm.film.application.CreateFilmCommand;
import dev.runfilm.film.application.FilmUploadService;
import dev.runfilm.storage.StorageProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FilmApiIntegrationTest {

    /** session-secrets.jsonl 과 DemoRepository 에 심어 둔 가짜 비밀값. 저장된 어디에도 남으면 안 된다. */
    static final List<String> PLANTED_SECRETS = List.of(
            "ghp_" + "Zz9Yy8Xx7Ww6Vv5Uu4Tt3Ss2Rr1Qq0Pp9Oo8",
            "hunter22-secret",
            "zz-plain-value-42",
            "cli-pass-777",
            "dev.person@example.com",
            "Users\\hong",
            "Users\\\\hong",
            "Users/hong",
            DemoRepository.REPO_ENV_SECRET,
            DemoRepository.REPO_LITERAL_SECRET,
            DemoRepository.COMMIT_TOKEN);

    @TempDir
    static Path tempDir;
    static byte[] bundle;

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper json;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    FilmUploadService uploadService;
    @Autowired
    AnalysisJobRunner jobRunner;
    @Autowired
    AnalysisService analysisService;
    @Autowired
    StorageProperties storageProperties;

    @BeforeAll
    static void createBundle() throws Exception {
        bundle = Files.readAllBytes(DemoRepository.createBundle(tempDir));
    }

    static byte[] fixture(String name) throws IOException {
        return resource("/fixtures/claudecode/" + name);
    }

    static byte[] resource(String path) throws IOException {
        try (InputStream in = FilmApiIntegrationTest.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        }
    }

    static MockMultipartFile sessionLog(String filename, byte[] content) {
        return new MockMultipartFile("sessionLogs", filename, "application/x-ndjson", content);
    }

    static MockMultipartFile repoBundle(byte[] content) {
        return new MockMultipartFile("repoBundle", "demo.bundle", "application/octet-stream", content);
    }

    MockMultipartHttpServletRequestBuilder upload(MockMultipartFile... files) {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/films");
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        return request;
    }

    JsonNode body(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    JsonNode waitForJob(JsonNode created) throws Exception {
        String statusUrl = created.get("statusUrl").asString();
        String token = created.get("editToken").asString();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode status = body(mvc.perform(get(statusUrl).header("X-Edit-Token", token)).andExpect(status().isOk()));
            String state = status.get("status").asString();
            if (state.equals("SUCCEEDED") || state.equals("FAILED")) {
                return status;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("분석이 60초 안에 끝나지 않았습니다");
    }

    String jobStatus(long jobId) {
        return jdbc.sql("SELECT status FROM analysis_job WHERE id = :id").param("id", jobId).query(String.class).single();
    }

    void waitForJobInDb(long jobId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            String status = jobStatus(jobId);
            if (status.equals("SUCCEEDED") || status.equals("FAILED")) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("작업 " + jobId + "이 끝나지 않았습니다");
    }

    @Nested
    class 업로드부터_공개까지 {

        @Test
        void 업로드하면_202를_받고_분석이_끝나면_slug_링크로_하이라이트를_본다() throws Exception {
            var result = mvc.perform(upload(
                            sessionLog("session-basic.jsonl", fixture("session-basic.jsonl")),
                            sessionLog("session-secrets.jsonl", fixture("session-secrets.jsonl")),
                            repoBundle(bundle))
                            .param("title", "로그인 API 메이킹 필름")
                            .param("description", "Claude Code로 만든 인증 API"))
                    .andExpect(status().isAccepted())
                    .andExpect(header().exists("Location"));
            JsonNode created = body(result);
            String slug = created.get("slug").asString();
            long filmId = created.get("filmId").asLong();
            assertThat(slug).hasSize(10);
            assertThat(created.get("editToken").asString()).hasSizeGreaterThan(40);
            assertThat(created.get("shareUrl").asString()).isEqualTo("http://localhost:3000/f/" + slug);
            assertThat(created.get("apiUrl").asString()).isEqualTo("/api/public/films/" + slug);

            JsonNode job = waitForJob(created);
            assertThat(job.get("status").asString()).as(job.toString()).isEqualTo("SUCCEEDED");
            assertThat(job.get("progress").asInt()).isEqualTo(100);
            assertThat(job.get("step").asString()).isEqualTo("DONE");

            JsonNode film = body(mvc.perform(get("/api/public/films/" + slug))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "max-age=60, public")));
            assertThat(film.get("status").asString()).isEqualTo("READY");
            assertThat(film.get("title").asString()).isEqualTo("로그인 API 메이킹 필름");
            assertThat(film.has("editToken")).isFalse();
            assertThat(film.get("stats").get("sessions").asInt()).isEqualTo(2);
            assertThat(film.get("stats").get("commits").asInt()).isEqualTo(4);
            assertThat(film.get("stats").get("maskedSecrets").asInt()).isGreaterThanOrEqualTo(8);
            assertThat(film.get("stats").get("sessionFormats").get("CLAUDE_CODE").asInt()).isEqualTo(2);
            // 판단 요약: 골든 파일에는 도구 거부 + 작업 중단 뒤 "README는 내가 쓸게. 대신 커밋해 줘"가 있다
            JsonNode judgment = film.get("stats").get("judgment");
            assertThat(judgment.get("requests").asInt()).isGreaterThanOrEqualTo(3);
            assertThat(judgment.get("rejections").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(judgment.get("firstRequest").get("text").asString()).startsWith("로그인 API 만들어 줘");
            assertThat(judgment.get("finalState").get("commits").asInt()).isEqualTo(4);
            assertThat(judgment.get("finalState").get("lastTest").get("status").asString()).isEqualTo("PASSED");

            List<String> kinds = new ArrayList<>();
            film.get("highlights").forEach(h -> kinds.add(h.get("kind").asString()));
            assertThat(kinds).contains("REQUEST", "DECISION");
            assertThat(film.get("totalSeconds").asInt()).isBetween(1, 120);
            assertThat(film.get("highlights").get(0).get("offsetSeconds").asInt()).isZero();
            JsonNode login = null;
            for (JsonNode h : film.get("highlights")) {
                if (h.get("details").get("asked").get("text").asString().startsWith("로그인 API 만들어 줘")) {
                    login = h;
                }
            }
            assertThat(login).as("첫 요청 하이라이트").isNotNull();
            assertThat(login.get("details").get("changed").get("fileCount").asInt()).isPositive();
            assertThat(login.get("details").get("testBadge").get("status").asString()).isEqualTo("PASSED");

            List<String> titles = new ArrayList<>();
            film.get("highlights").forEach(h -> titles.add(h.get("title").asString()));
            assertThat(titles).contains("거절과 결정 · 거절");

            // 전체 흐름: 모든 사용자 턴, 하이라이트로 뽑힌 것 표시
            JsonNode turns = film.get("turns");
            assertThat(turns.size()).isEqualTo(film.get("stats").get("turns").asInt());
            int highlighted = 0;
            for (JsonNode t : turns) {
                highlighted += t.get("highlighted").asBoolean() ? 1 : 0;
                assertThat(t.get("labels").size()).isPositive();
            }
            assertThat(highlighted).isEqualTo(film.get("highlights").size());

            assertThat(rowCount("timeline_event", filmId)).isGreaterThan(20);
            assertThat(rowCount("git_commit", filmId)).isEqualTo(4);
            assertNoPlantedSecretsStored(filmId);
            assertRawFilesDeleted(filmId);
        }

        void assertNoPlantedSecretsStored(long filmId) {
            List<String> stored = new ArrayList<>();
            stored.addAll(texts("SELECT summary || ' ' || coalesce(file_path, '') || ' ' || payload::text FROM timeline_event WHERE film_id = :id", filmId));
            stored.addAll(texts("SELECT message FROM git_commit WHERE film_id = :id", filmId));
            stored.addAll(texts("""
                    SELECT coalesce(f.patch, '') FROM commit_file f JOIN git_commit c ON c.id = f.commit_id
                     WHERE c.film_id = :id""", filmId));
            stored.addAll(texts("SELECT title || description || diff::text || details::text FROM highlight WHERE film_id = :id", filmId));
            stored.addAll(texts("SELECT stats::text FROM film WHERE id = :id", filmId));
            stored.addAll(texts("""
                    SELECT text || coalesce(pasted_text, '') || labels::text || outcome::text
                      FROM user_turn WHERE film_id = :id""", filmId));

            String all = String.join("\n", stored);
            for (String secret : PLANTED_SECRETS) {
                assertThat(all).as("저장된 데이터에 남은 비밀값: " + secret).doesNotContain(secret);
            }
            assertThat(all).contains("[MASKED:GITHUB_TOKEN]", "[MASKED:ENV_VALUE]", "[MASKED:CLI_SECRET]",
                    "[MASKED:EMAIL]", "[USER]", "[MASKED:SECRET_LITERAL]");
        }

        void assertRawFilesDeleted(long filmId) {
            Integer remaining = jdbc.sql("SELECT count(*) FROM source_file WHERE film_id = :id AND storage_key IS NOT NULL")
                    .param("id", filmId).query(Integer.class).single();
            assertThat(remaining).isZero();
            assertThat(storageProperties.dir().resolve("films").resolve(String.valueOf(filmId))).doesNotExist();
        }

        @Test
        void 저장소_없이_세션_로그만_올려도_분석한다() throws Exception {
            JsonNode created = body(mvc.perform(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")))
                            .param("title", "세션만"))
                    .andExpect(status().isAccepted()));

            JsonNode job = waitForJob(created);

            assertThat(job.get("status").asString()).isEqualTo("SUCCEEDED");
        }

        @Test
        void 업로드_화면용_설정을_준다() throws Exception {
            JsonNode options = body(mvc.perform(get("/api/films/options")).andExpect(status().isOk()));

            assertThat(options.get("tokenRequired").asBoolean()).isFalse();
            assertThat(options.get("maxSessionFiles").asInt()).isEqualTo(20);
            assertThat(options.get("maxSessionLogMb").asLong()).isEqualTo(50);
            assertThat(options.get("formats").toString()).contains("CLAUDE_CODE", "CURSOR", "CODEX");
        }

        @Test
        void Cursor와_Codex_로그도_형식을_알아서_분석한다() throws Exception {
            JsonNode created = body(mvc.perform(upload(
                            sessionLog("cursor.jsonl", resource("/fixtures/cursor/transcript-basic.jsonl")),
                            sessionLog("codex.jsonl", resource("/fixtures/codex/rollout-basic.jsonl")))
                            .param("title", "여러 도구"))
                    .andExpect(status().isAccepted()));

            JsonNode job = waitForJob(created);

            assertThat(job.get("status").asString()).isEqualTo("SUCCEEDED");
            assertThat(jdbc.sql("SELECT kind FROM source_file WHERE film_id = :id ORDER BY id")
                    .param("id", created.get("filmId").asLong()).query(String.class).list())
                    .containsExactly("CURSOR_JSONL", "CODEX_JSONL");
        }

        @Test
        void 같은_파일을_두_번_올리면_하나만_쓴다() throws Exception {
            byte[] log = fixture("session-basic.jsonl");
            JsonNode created = body(mvc.perform(upload(sessionLog("a.jsonl", log), sessionLog("b.jsonl", log))
                            .param("title", "중복"))
                    .andExpect(status().isAccepted()));
            waitForJob(created);

            assertThat(rowCount("source_file", created.get("filmId").asLong())).isEqualTo(1);
        }
    }

    @Nested
    class 접근_제어 {

        @Test
        void 작업_상태는_편집_토큰이_맞아야_보인다() throws Exception {
            JsonNode created = body(mvc.perform(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")))
                    .param("title", "토큰")).andExpect(status().isAccepted()));
            String statusUrl = created.get("statusUrl").asString();

            mvc.perform(get(statusUrl)).andExpect(status().isNotFound());
            mvc.perform(get(statusUrl).header("X-Edit-Token", "wrong-token")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404));
            long otherJob = created.get("jobId").asLong() + 100_000;
            mvc.perform(get("/api/films/" + created.get("filmId").asLong() + "/jobs/" + otherJob)
                    .header("X-Edit-Token", created.get("editToken").asString())).andExpect(status().isNotFound());
            waitForJob(created);
        }

        @Test
        void 없는_slug와_형식이_틀린_slug는_404() throws Exception {
            mvc.perform(get("/api/public/films/abcdefghjk")).andExpect(status().isNotFound());
            mvc.perform(get("/api/public/films/' OR 1=1 --")).andExpect(status().isNotFound());
        }
    }

    @Nested
    class 업로드_검증 {

        int films() {
            return jdbc.sql("SELECT count(*) FROM film").query(Integer.class).single();
        }

        void rejected(MockMultipartHttpServletRequestBuilder request, String detailPart) throws Exception {
            int before = films();
            mvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(detailPart)));
            assertThat(films()).as("거부된 요청은 필름을 만들지 않는다").isEqualTo(before);
        }

        @Test
        void 세션_로그가_없으면_400() throws Exception {
            rejected(upload(repoBundle(bundle)).param("title", "t"), "세션 로그");
        }

        @Test
        void 제목이_없으면_400() throws Exception {
            rejected(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl"))).param("title", "  "), "title");
        }

        @Test
        void 확장자가_jsonl이_아니면_400() throws Exception {
            rejected(upload(sessionLog("a.txt", fixture("session-basic.jsonl"))).param("title", "t"), ".jsonl");
        }

        @Test
        void JSON_Lines가_아니면_400() throws Exception {
            rejected(upload(sessionLog("a.jsonl", "<html>not json</html>".getBytes())).param("title", "t"), "JSON Lines");
        }

        @Test
        void 세션_로그가_너무_많으면_400() throws Exception {
            MockMultipartHttpServletRequestBuilder request = multipart("/api/films");
            for (int i = 0; i < 21; i++) {
                request.file(sessionLog("s" + i + ".jsonl", ("{\"n\":" + i + "}\n").getBytes()));
            }
            rejected(request.param("title", "t"), "최대 20개");
        }

        @Test
        void git_bundle이_아니면_400() throws Exception {
            rejected(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")),
                    repoBundle("PK\u0003\u0004 zip file".getBytes())).param("title", "t"), "git bundle");
        }

        @Test
        void bundle과_경로를_함께_주면_400() throws Exception {
            rejected(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")), repoBundle(bundle))
                    .param("title", "t").param("repoPath", "/repos/x"), "함께 쓸 수 없습니다");
        }

        @Test
        void 서버_경로_입력이_꺼져_있으면_400() throws Exception {
            rejected(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")))
                    .param("title", "t").param("repoPath", "/etc"), "allowed-roots");
        }
    }

    @Nested
    class 분석_실패 {

        @Test
        void 이벤트가_하나도_없으면_작업과_필름이_FAILED가_되고_원본은_지운다() throws Exception {
            JsonNode created = body(mvc.perform(upload(sessionLog("bad.jsonl", "{\"type\":\"custom-title\"}\n{broken\n".getBytes()))
                    .param("title", "빈 로그")).andExpect(status().isAccepted()));

            JsonNode job = waitForJob(created);

            assertThat(job.get("status").asString()).isEqualTo("FAILED");
            assertThat(job.get("error").asString()).contains("분석할 이벤트가 없습니다");
            JsonNode film = body(mvc.perform(get("/api/public/films/" + created.get("slug").asString()))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store")));
            assertThat(film.get("status").asString()).isEqualTo("FAILED");
            assertThat(film.get("highlights")).isEmpty();
            assertThat(storageProperties.dir().resolve("films").resolve(created.get("filmId").asString())).doesNotExist();
        }

        @Test
        void 깨진_bundle은_읽을_수_있는_오류로_실패한다() throws Exception {
            byte[] corrupt = "# v2 git bundle\nnot-a-sha refs/heads/main\n\ngarbage".getBytes();
            JsonNode created = body(mvc.perform(upload(sessionLog("a.jsonl", fixture("session-basic.jsonl")), repoBundle(corrupt))
                    .param("title", "깨진 저장소")).andExpect(status().isAccepted()));

            JsonNode job = waitForJob(created);

            assertThat(job.get("status").asString()).isEqualTo("FAILED");
            assertThat(job.get("error").asString()).isEqualTo("올바른 git bundle 파일이 아닙니다");
        }
    }

    @Nested
    class 작업_실행_보장 {

        long createWithoutSubmitting(String title) throws IOException {
            var command = new CreateFilmCommand(title, null,
                    List.of(sessionLog("a.jsonl", fixture("session-basic.jsonl"))), null, null, false);
            return uploadService.create(command).jobId();
        }

        @Test
        void 서버가_꺼져서_끝나지_못한_작업을_다시_켜질_때_이어서_실행한다() throws Exception {
            long queued = createWithoutSubmitting("대기 중에 꺼짐");
            long running = createWithoutSubmitting("실행 중에 꺼짐");
            jdbc.sql("UPDATE analysis_job SET status = 'RUNNING', step = 'PARSING_SESSIONS', attempts = 1 WHERE id = :id")
                    .param("id", running).update();

            jobRunner.resumeUnfinished();

            waitForJobInDb(queued);
            waitForJobInDb(running);
            assertThat(jobStatus(queued)).isEqualTo("SUCCEEDED");
            assertThat(jobStatus(running)).isEqualTo("SUCCEEDED");
            Integer attempts = jdbc.sql("SELECT attempts FROM analysis_job WHERE id = :id").param("id", running)
                    .query(Integer.class).single();
            assertThat(attempts).isEqualTo(2);
        }

        @Test
        void 같은_작업을_두_번_실행해도_한_번만_처리한다() throws Exception {
            long jobId = createWithoutSubmitting("중복 실행");

            analysisService.run(jobId);
            analysisService.run(jobId);

            assertThat(jobStatus(jobId)).isEqualTo("SUCCEEDED");
            Integer attempts = jdbc.sql("SELECT attempts FROM analysis_job WHERE id = :id").param("id", jobId)
                    .query(Integer.class).single();
            assertThat(attempts).isEqualTo(1);
        }
    }

    int rowCount(String table, long filmId) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE film_id = :id").param("id", filmId)
                .query(Integer.class).single();
    }

    List<String> texts(String sql, long filmId) {
        return jdbc.sql(sql).param("id", filmId).query(String.class).list();
    }
}
