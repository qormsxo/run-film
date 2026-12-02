package dev.runfilm.ingest.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import dev.runfilm.ingest.git.route.ApiRoute;
import dev.runfilm.ingest.git.route.RouteExtractor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitHistoryReaderTest {

    static final Instant T0 = Instant.parse("2026-11-30T01:00:00Z");

    static final String CONTROLLER_V1 = """
            package demo;

            @RestController
            @RequestMapping("/api/users")
            public class UserController {

                @GetMapping
                public String list() { return "[]"; }

                @GetMapping("/{id}")
                public String get(@PathVariable long id) { return "{}"; }
            }
            """;

    /** V1에서 list() 한 줄을 고치고(-1 +1) create()를 추가(+3) */
    static final String CONTROLLER_V2 = """
            package demo;

            @RestController
            @RequestMapping("/api/users")
            public class UserController {

                @GetMapping
                public String list() { return "[...]"; }

                @GetMapping("/{id}")
                public String get(@PathVariable long id) { return "{}"; }

                @PostMapping
                public String create() { return "{}"; }
            }
            """;

    /** V2에서 get() 메서드 3줄 삭제 */
    static final String CONTROLLER_V3 = """
            package demo;

            @RestController
            @RequestMapping("/api/users")
            public class UserController {

                @GetMapping
                public String list() { return "[...]"; }

                @PostMapping
                public String create() { return "{}"; }
            }
            """;

    static final String FASTAPI_MAIN = """
            from fastapi import FastAPI, APIRouter

            app = FastAPI()
            router = APIRouter(prefix="/items")


            @app.get("/health")
            def health():
                return {"ok": True}


            @router.get("/{item_id}")
            def read_item(item_id: int):
                return {"id": item_id}
            """;

    static final String CONTROLLER_PATH = "src/main/java/demo/UserController.java";
    static final String MOVED_CONTROLLER_PATH = "src/main/java/demo/api/UserController.java";

    @TempDir
    Path tempDir;

    TestRepository repo;

    @BeforeEach
    void createHistory() throws Exception {
        repo = TestRepository.init(tempDir.resolve("repo"));
        repo.write(CONTROLLER_PATH, CONTROLLER_V1)
                .write("README.md", "# Demo\n\nhello\n")
                .commit("feat: 사용자 조회 API", T0);
        repo.write(CONTROLLER_PATH, CONTROLLER_V2)
                .commit("feat: 사용자 생성 API\n\n본문은 subject에 포함되지 않는다", T0.plus(hours(1)));
        repo.write("app/main.py", FASTAPI_MAIN)
                .commit("feat: FastAPI 앱 추가", T0.plus(hours(2)));
        repo.move("README.md", "docs/README.md")
                .commit("docs: README 이동", T0.plus(hours(3)));
        repo.write(CONTROLLER_PATH, CONTROLLER_V3)
                .writeBytes("assets/logo.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 0, 0, 1, 2, 3})
                .commit("refactor: 단건 조회 제거, 로고 추가", T0.plus(hours(4)));
        repo.move(CONTROLLER_PATH, MOVED_CONTROLLER_PATH)
                .commit("refactor: 패키지 이동", T0.plus(hours(5)));
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    private GitHistory read(GitIngestProperties properties) {
        return new GitHistoryReader(new RouteExtractor(), properties).read(repo.git().getRepository());
    }

    private GitHistory read() {
        return read(GitIngestProperties.defaults());
    }

    @Test
    void 커밋을_오래된_순서로_읽는다() {
        GitHistory history = read();

        assertThat(history.ref()).isEqualTo("refs/heads/main");
        assertThat(history.truncated()).isFalse();
        assertThat(history.commits())
                .extracting(GitCommit::subject, GitCommit::committedAt)
                .containsExactly(
                        tuple("feat: 사용자 조회 API", T0),
                        tuple("feat: 사용자 생성 API", T0.plus(hours(1))),
                        tuple("feat: FastAPI 앱 추가", T0.plus(hours(2))),
                        tuple("docs: README 이동", T0.plus(hours(3))),
                        tuple("refactor: 단건 조회 제거, 로고 추가", T0.plus(hours(4))),
                        tuple("refactor: 패키지 이동", T0.plus(hours(5))));
    }

    @Test
    void 커밋_메타데이터를_담는다() {
        List<GitCommit> commits = read().commits();
        GitCommit first = commits.get(0);
        GitCommit second = commits.get(1);

        assertThat(first.parentShas()).isEmpty();
        assertThat(second.parentShas()).containsExactly(first.sha());
        assertThat(second.sha()).hasSize(40);
        assertThat(second.shortSha()).isEqualTo(second.sha().substring(0, 7));
        assertThat(second.authorName()).isEqualTo("Tester");
        assertThat(second.authoredAt()).isEqualTo(T0.plus(hours(1)));
        assertThat(second.zoneOffset()).isEqualTo(TestRepository.KST);
        assertThat(second.message()).contains("본문은 subject에 포함되지 않는다");
        assertThat(second.isMerge()).isFalse();
    }

    @Test
    void 첫_커밋은_빈_트리와_비교해_모든_파일을_추가로_본다() {
        GitCommit first = read().commits().get(0);

        assertThat(first.files())
                .extracting(GitFileChange::changeType, GitFileChange::path, GitFileChange::insertions, GitFileChange::deletions)
                .containsExactlyInAnyOrder(
                        tuple(ChangeType.ADDED, "README.md", 3, 0),
                        tuple(ChangeType.ADDED, CONTROLLER_PATH, lineCount(CONTROLLER_V1), 0));
        assertThat(first.insertions()).isEqualTo(3 + lineCount(CONTROLLER_V1));
    }

    @Test
    void 수정된_파일의_추가_삭제_줄_수와_patch를_담는다() {
        GitCommit second = read().commits().get(1);

        assertThat(second.files()).singleElement().satisfies(file -> {
            assertThat(file.changeType()).isEqualTo(ChangeType.MODIFIED);
            assertThat(file.path()).isEqualTo(CONTROLLER_PATH);
            assertThat(file.oldPath()).isNull();
            assertThat(file.insertions()).isEqualTo(4);
            assertThat(file.deletions()).isEqualTo(1);
            assertThat(file.binary()).isFalse();
            assertThat(file.patch())
                    .contains("-    public String list() { return \"[]\"; }")
                    .contains("+    public String list() { return \"[...]\"; }")
                    .contains("+    @PostMapping");
            assertThat(file.patchTruncated()).isFalse();
        });
    }

    @Test
    void 이름이_바뀐_파일은_RENAMED와_원래_경로를_담는다() {
        GitCommit renamed = read().commits().get(3);

        assertThat(renamed.files())
                .extracting(GitFileChange::changeType, GitFileChange::oldPath, GitFileChange::path,
                        GitFileChange::insertions, GitFileChange::deletions)
                .containsExactly(tuple(ChangeType.RENAMED, "README.md", "docs/README.md", 0, 0));
    }

    @Test
    void 바이너리_파일은_줄_수와_patch_없이_표시한다() {
        GitCommit commit = read().commits().get(4);

        assertThat(commit.files())
                .extracting(GitFileChange::path, GitFileChange::changeType, GitFileChange::binary,
                        GitFileChange::insertions, GitFileChange::deletions)
                .containsExactlyInAnyOrder(
                        tuple("assets/logo.png", ChangeType.ADDED, true, 0, 0),
                        tuple(CONTROLLER_PATH, ChangeType.MODIFIED, false, 0, 3));
        assertThat(commit.files())
                .filteredOn(GitFileChange::binary)
                .extracting(GitFileChange::patch)
                .containsOnlyNulls();
    }

    @Test
    void 커밋마다_새로_생긴_라우트와_사라진_라우트를_뽑는다() {
        List<GitCommit> commits = read().commits();

        assertThat(keys(commits.get(0).newRoutes())).containsExactly("GET /api/users", "GET /api/users/{id}");
        assertThat(keys(commits.get(1).newRoutes())).containsExactly("POST /api/users");
        assertThat(keys(commits.get(2).newRoutes())).containsExactly("GET /health", "GET /items/{item_id}");
        assertThat(commits.get(3).newRoutes()).isEmpty();
        assertThat(commits.get(4).newRoutes()).isEmpty();
        assertThat(keys(commits.get(4).removedRoutes())).containsExactly("GET /api/users/{id}");

        assertThat(commits.subList(0, 4)).allSatisfy(c -> assertThat(c.removedRoutes()).isEmpty());
    }

    @Test
    void 라우트가_있는_파일을_옮기기만_하면_새_라우트로_보지_않는다() {
        GitCommit moved = read().commits().get(5);

        assertThat(moved.files())
                .extracting(GitFileChange::changeType, GitFileChange::oldPath, GitFileChange::path)
                .containsExactly(tuple(ChangeType.RENAMED, CONTROLLER_PATH, MOVED_CONTROLLER_PATH));
        assertThat(moved.newRoutes()).isEmpty();
        assertThat(moved.removedRoutes()).isEmpty();
    }

    @Test
    void 라우트에는_정의된_파일_경로가_들어간다() {
        GitCommit first = read().commits().get(0);

        assertThat(first.newRoutes()).extracting(ApiRoute::file).containsOnly(CONTROLLER_PATH);
    }

    @Test
    void 최대_커밋_수를_넘으면_최근_커밋만_남기고_잘렸다고_표시한다() {
        GitHistory history = read(new GitIngestProperties(null, 2, null, null, null));

        assertThat(history.truncated()).isTrue();
        assertThat(history.commits())
                .extracting(GitCommit::subject)
                .containsExactly("refactor: 단건 조회 제거, 로고 추가", "refactor: 패키지 이동");
    }

    @Test
    void patch는_설정한_길이에서_자르고_0이면_저장하지_않는다() {
        GitFileChange truncated = read(new GitIngestProperties(null, null, 50, null, null))
                .commits().get(1).files().get(0);
        assertThat(truncated.patch()).hasSize(50);
        assertThat(truncated.patchTruncated()).isTrue();
        assertThat(truncated.insertions()).isEqualTo(4);

        GitFileChange disabled = read(new GitIngestProperties(null, null, 0, null, null))
                .commits().get(1).files().get(0);
        assertThat(disabled.patch()).isNull();
        assertThat(disabled.insertions()).isEqualTo(4);
    }

    @Test
    void 지정한_ref부터_읽는다() throws Exception {
        repo.git().branchCreate().setName("feature").setStartPoint("HEAD~5").call();
        GitHistoryReader reader = new GitHistoryReader(new RouteExtractor(), GitIngestProperties.defaults());

        GitHistory history = reader.read(repo.git().getRepository(), "refs/heads/feature");

        assertThat(history.ref()).isEqualTo("refs/heads/feature");
        assertThat(history.commits()).extracting(GitCommit::subject).containsExactly("feat: 사용자 조회 API");
    }

    @Test
    void 없는_ref는_예외() {
        GitHistoryReader reader = new GitHistoryReader(new RouteExtractor(), GitIngestProperties.defaults());

        assertThatThrownBy(() -> reader.read(repo.git().getRepository(), "refs/heads/nope"))
                .isInstanceOf(GitIngestException.class)
                .hasMessageContaining("refs/heads/nope");
    }

    @Test
    void 머지_커밋은_첫_번째_부모와_비교한다() throws Exception {
        var git = repo.git();
        git.checkout().setCreateBranch(true).setName("side").call();
        repo.write("side.txt", "side\n").commit("side 작업", T0.plus(hours(6)));
        git.checkout().setName("main").call();
        repo.write("main.txt", "main\n").commit("main 작업", T0.plus(hours(7)));
        var ident = new org.eclipse.jgit.lib.PersonIdent("Tester", "tester@example.com", T0.plus(hours(8)), TestRepository.KST);
        git.merge()
                .include(git.getRepository().resolve("side"))
                .setCommit(false)
                .call();
        git.commit().setMessage("Merge side").setAuthor(ident).setCommitter(ident).call();

        GitCommit merge = read().commits().getLast();

        assertThat(merge.subject()).isEqualTo("Merge side");
        assertThat(merge.isMerge()).isTrue();
        assertThat(merge.files()).extracting(GitFileChange::path).containsExactly("side.txt");
    }

    private static List<String> keys(List<ApiRoute> routes) {
        return routes.stream().map(ApiRoute::key).toList();
    }

    private static int lineCount(String text) {
        return (int) text.lines().count();
    }

    private static Duration hours(int h) {
        return Duration.ofHours(h);
    }
}
