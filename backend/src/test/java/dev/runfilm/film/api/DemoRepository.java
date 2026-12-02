package dev.runfilm.film.api;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.transport.BundleWriter;

/**
 * 통합 테스트용 git 저장소. 세션 골든 파일(10:00 ~ 10:02)과 시간이 맞물리도록 커밋 시각을 정했다.
 *
 * <ul>
 *   <li>09:00 init: src/, frontend/ 모듈 (새 모듈)</li>
 *   <li>10:00:47 로그인·회원 API (GET /api/users는 새 API)</li>
 *   <li>10:30 .env와 설정 추가 (비밀값 → 마스킹 대상)</li>
 *   <li>11:00 Big.java 대규모 수정 (큰 리팩터링)</li>
 * </ul>
 */
final class DemoRepository {

    static final String REPO_ENV_SECRET = "repo-plain-value-9";
    static final String REPO_LITERAL_SECRET = "abcd-repo-key-1234";
    static final String COMMIT_TOKEN = "ghp_" + "Qq1Ww2Ee3Rr4Tt5Yy6Uu7Ii8Oo9Pp0Aa1Ss2D";

    private DemoRepository() {
    }

    static Path createBundle(Path dir) throws Exception {
        Path work = dir.resolve("demo-repo");
        try (Git git = Git.init().setDirectory(work.toFile()).setInitialBranch("main").call()) {
            write(work, "src/main/java/demo/App.java", "class App {}\n");
            write(work, "src/main/java/demo/Util.java", "class Util {}\n");
            write(work, "src/main/java/demo/Big.java", lines("int a%d = %d;", 200));
            write(work, "frontend/package.json", "{}\n");
            write(work, "frontend/src/main.tsx", "export {}\n");
            commit(git, "init", "09:00:00");

            write(work, "src/main/java/demo/AuthController.java", """
                    @RestController
                    @RequestMapping("/api/auth")
                    class AuthController {
                        @PostMapping("/login")
                        String login() { return "ok"; }
                    }
                    """);
            write(work, "src/main/java/demo/UserController.java", """
                    @RestController
                    class UserController {
                        @GetMapping("/api/users")
                        String list() { return "[]"; }
                    }
                    """);
            commit(git, "feat: 로그인·회원 API", "10:00:47");

            write(work, ".env", "REPO_SECRET=" + REPO_ENV_SECRET + "\n");
            write(work, "src/main/java/demo/Config.java",
                    "class Config {\n    String apiKey = \"" + REPO_LITERAL_SECRET + "\";\n}\n");
            commit(git, "chore: 설정 추가 (토큰 " + COMMIT_TOKEN + ")", "10:30:00");

            write(work, "src/main/java/demo/Big.java", lines("long b%d = %d;", 150) + lines("int a%d = %d;", 50));
            commit(git, "refactor: Big 정리", "11:00:00");

            Path bundle = dir.resolve("demo.bundle");
            BundleWriter writer = new BundleWriter(git.getRepository());
            writer.include(git.getRepository().exactRef(Constants.R_HEADS + "main"));
            writer.include(Constants.HEAD, git.getRepository().resolve(Constants.HEAD));
            try (OutputStream out = Files.newOutputStream(bundle)) {
                writer.writeBundle(NullProgressMonitor.INSTANCE, out);
            }
            return bundle;
        }
    }

    private static void commit(Git git, String message, String time) throws Exception {
        git.add().addFilepattern(".").call();
        PersonIdent ident = new PersonIdent("Tester", "tester@example.com",
                Instant.parse("2026-11-30T" + time + "Z"), ZoneOffset.UTC);
        git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).call();
    }

    private static void write(Path work, String path, String content) throws IOException {
        Path file = work.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static String lines(String format, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(String.format(format, i, i)).append('\n');
        }
        return sb.toString();
    }
}
