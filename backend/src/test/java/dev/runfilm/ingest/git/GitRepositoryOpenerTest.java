package dev.runfilm.ingest.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import dev.runfilm.ingest.git.route.RouteExtractor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitRepositoryOpenerTest {

    static final Instant T0 = Instant.parse("2026-11-30T01:00:00Z");

    @TempDir
    Path tempDir;

    Path allowedRoot;
    TestRepository repo;
    final GitHistoryReader reader = new GitHistoryReader(new RouteExtractor(), GitIngestProperties.defaults());

    @BeforeEach
    void createRepository() throws Exception {
        allowedRoot = Files.createDirectories(tempDir.resolve("repos"));
        repo = TestRepository.init(allowedRoot.resolve("demo"));
        repo.write("src/A.java", """
                @RestController
                class A {
                    @GetMapping("/a") String a() { return ""; }
                }
                """).commit("first", T0);
        repo.write("README.md", "hi\n").commit("second", T0.plusSeconds(60));
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    private GitRepositoryOpener opener(List<Path> allowedRoots) {
        return new GitRepositoryOpener(GitIngestProperties.defaults().withAllowedRoots(allowedRoots));
    }

    private List<String> localShas() {
        return reader.read(repo.git().getRepository()).commits().stream().map(GitCommit::sha).toList();
    }

    @Nested
    class 로컬_경로 {

        @Test
        void 허용된_루트_아래의_작업_디렉터리를_연다() {
            try (OpenedRepository opened = opener(List.of(allowedRoot)).openLocal(repo.workTree())) {
                GitHistory history = reader.read(opened.repository());

                assertThat(history.commits()).extracting(GitCommit::sha).isEqualTo(localShas());
                assertThat(history.commits().getFirst().newRoutes()).extracting(r -> r.key()).containsExactly("GET /a");
            }
        }

        @Test
        void git_디렉터리를_직접_줘도_연다() {
            try (OpenedRepository opened = opener(List.of(allowedRoot)).openLocal(repo.workTree().resolve(".git"))) {
                assertThat(reader.read(opened.repository()).commits()).hasSize(2);
            }
        }

        @Test
        void 허용_루트가_비어_있으면_경로_입력을_막는다() {
            assertThatThrownBy(() -> opener(List.of()).openLocal(repo.workTree()))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("allowed-roots");
        }

        @Test
        void 빈_문자열_루트는_현재_디렉터리로_취급하지_않는다() {
            assertThat(GitIngestProperties.defaults().withAllowedRoots(List.of(Path.of(""))).allowedRoots()).isEmpty();
        }

        @Test
        void 허용_루트_밖의_경로는_막는다() throws Exception {
            Path otherRoot = Files.createDirectories(tempDir.resolve("other"));

            assertThatThrownBy(() -> opener(List.of(otherRoot)).openLocal(repo.workTree()))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("허용되지 않은 경로");
        }

        @Test
        void 상대_경로로_루트_밖을_가리켜도_막는다() throws Exception {
            Path otherRoot = Files.createDirectories(tempDir.resolve("other"));
            Path escaping = otherRoot.resolve("..").resolve("repos").resolve("demo");

            assertThatThrownBy(() -> opener(List.of(otherRoot)).openLocal(escaping))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("허용되지 않은 경로");
        }

        @Test
        void 저장소의_하위_디렉터리는_상위로_올라가_찾지_않는다() {
            Path subdirectory = repo.workTree().resolve("src");

            assertThatThrownBy(() -> opener(List.of(allowedRoot)).openLocal(subdirectory))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("git 저장소가 아닙니다");
        }

        @Test
        void 없는_경로는_예외() {
            assertThatThrownBy(() -> opener(List.of(allowedRoot)).openLocal(allowedRoot.resolve("missing")))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("경로를 찾을 수 없습니다");
        }
    }

    @Nested
    class 번들 {

        @Test
        void HEAD가_든_bundle을_풀어서_같은_기록을_읽는다() throws Exception {
            Path bundle = repo.writeBundle(tempDir.resolve("demo.bundle"), true);

            try (OpenedRepository opened = opener(List.of()).openBundle(bundle)) {
                GitHistory history = reader.read(opened.repository());

                assertThat(history.ref()).isEqualTo("refs/heads/main");
                assertThat(history.commits()).extracting(GitCommit::sha).isEqualTo(localShas());
                assertThat(history.commits().getFirst().newRoutes()).extracting(r -> r.key()).containsExactly("GET /a");
            }
        }

        @Test
        void HEAD가_없는_bundle은_main_브랜치를_읽는다() throws Exception {
            Path bundle = repo.writeBundle(tempDir.resolve("no-head.bundle"), false);

            try (OpenedRepository opened = opener(List.of()).openBundle(bundle)) {
                GitHistory history = reader.read(opened.repository());

                assertThat(history.ref()).isEqualTo("refs/heads/main");
                assertThat(history.commits()).extracting(GitCommit::sha).isEqualTo(localShas());
            }
        }

        @Test
        void 닫으면_임시_저장소를_지운다() throws Exception {
            Path bundle = repo.writeBundle(tempDir.resolve("demo.bundle"), true);

            Path extracted;
            try (OpenedRepository opened = opener(List.of()).openBundle(bundle)) {
                extracted = opened.repository().getDirectory().toPath();
                assertThat(extracted).exists();
            }

            assertThat(extracted).doesNotExist();
        }

        @Test
        void bundle이_아닌_파일은_예외() throws Exception {
            Path garbage = Files.writeString(tempDir.resolve("fake.bundle"), "this is not a bundle");

            assertThatThrownBy(() -> opener(List.of()).openBundle(garbage))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("올바른 git bundle 파일이 아닙니다");
        }

        @Test
        void 설정보다_큰_bundle은_예외() throws Exception {
            Path bundle = repo.writeBundle(tempDir.resolve("demo.bundle"), true);
            GitRepositoryOpener strict = new GitRepositoryOpener(new GitIngestProperties(null, null, null, null, 10L));

            assertThatThrownBy(() -> strict.openBundle(bundle))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("너무 큽니다");
        }

        @Test
        void 없는_파일은_예외() {
            assertThatThrownBy(() -> opener(List.of()).openBundle(tempDir.resolve("missing.bundle")))
                    .isInstanceOf(GitIngestException.class)
                    .hasMessageContaining("찾을 수 없습니다");
        }
    }
}
