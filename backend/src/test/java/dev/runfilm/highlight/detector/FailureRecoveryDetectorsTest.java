package dev.runfilm.highlight.detector;

import static dev.runfilm.highlight.TimelineBuilder.timeline;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class FailureRecoveryDetectorsTest {

    static DetectionContext context(List<TimelineEvent> events) {
        return new DetectionContext(events, HighlightProperties.defaults(), new RouteExtractor());
    }

    @Nested
    class 테스트_실패에서_통과 {

        final TestRedToGreenDetector detector = new TestRedToGreenDetector();

        @Test
        void 실패하다가_코드를_고친_뒤_통과한_순간을_잡는다() {
            var builder = timeline()
                    .command("./gradlew test", 1, "AuthServiceTest > login() FAILED\n3 tests completed, 1 failed")
                    .edit("src/AuthService.java", "return false;", "return true;")
                    .command("./gradlew test", 1, "AuthServiceTest > logout() FAILED")
                    .wait(Duration.ofMinutes(3))
                    .edit("src/AuthService.java", "a", "b\nc")
                    .write("src/Token.java", "class Token {}\n");
            var events = builder.command("./gradlew test", 0, "BUILD SUCCESSFUL").build();
            int greenResult = events.size() - 1;

            List<Highlight> highlights = detector.detect(context(events));

            assertThat(highlights).singleElement().satisfies(h -> {
                assertThat(h.kind()).isEqualTo(HighlightKind.TEST_RED_TO_GREEN);
                assertThat(h.title()).isEqualTo("테스트 실패 → 통과: gradlew test");
                assertThat(h.description())
                        .isEqualTo("'AuthServiceTest > logout() FAILED' · 실패 2번 → 파일 2개 수정 → 4분 만에 통과");
                assertThat(h.triggerIndex()).isEqualTo(greenResult);
                assertThat(h.occurredAt()).isEqualTo(events.get(greenResult).occurredAt());
                assertThat(h.evidenceIndexes()).contains(0, 1, greenResult - 1, greenResult);
                assertThat(h.details())
                        .containsEntry("failures", 2)
                        .containsEntry("editedFiles", List.of("src/AuthService.java", "src/Token.java"));
                assertThat(h.diff().filesChanged()).isEqualTo(2);
                assertThat(h.diff().approximate()).isTrue();
                assertThat(h.diff().insertions()).isEqualTo(1 + 2 + 1);
                assertThat(h.diff().deletions()).isEqualTo(1 + 1);
                assertThat(h.score()).isEqualTo(TestRedToGreenDetector.BASE_SCORE + 2 * 2 + 3);
            });
        }

        @Test
        void 테스트_명령의_형태가_달라도_같은_테스트로_본다() {
            var events = timeline()
                    .command("./gradlew test", 1, "FAILED")
                    .edit("A.java", "x", "y")
                    .command("docker run --rm -w /w eclipse-temurin:21-jdk sh ./gradlew test --tests '*AuthTest'", 0, "ok")
                    .build();

            assertThat(detector.detect(context(events))).singleElement()
                    .extracting(Highlight::title).isEqualTo("테스트 실패 → 통과: gradlew test");
        }

        @Test
        void 코드_수정_없이_다시_돌려서_통과한_경우는_세지_않는다() {
            var events = timeline()
                    .command("npm test", 1, "1 failed")
                    .prompt("다시 돌려 봐")
                    .command("npm test", 0, "all passed")
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 거부된_수정은_코드_수정으로_치지_않는다() {
            var events = timeline()
                    .command("pytest", 1, "1 failed")
                    .rejectedWrite("app.py", "x = 1")
                    .command("pytest", 0, "1 passed")
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 거부되거나_결과를_모르는_실행은_건너뛴다() {
            var events = timeline()
                    .rejectedCommand("./gradlew test")
                    .edit("A.java", "x", "y")
                    .command("./gradlew test", 0, "ok")
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 통과_후_다시_실패하고_통과하면_두_번_잡는다() {
            var events = timeline()
                    .command("pytest", 1, "E   AssertionError")
                    .edit("a.py", "1", "2")
                    .command("pytest", 0, "ok")
                    .command("pytest -k slow", 1, "E   TimeoutError")
                    .edit("b.py", "1", "2")
                    .command("pytest -k slow", 0, "ok")
                    .build();

            assertThat(detector.detect(context(events)))
                    .extracting(h -> h.details().get("failureReason"))
                    .containsExactly("E   AssertionError", "E   TimeoutError");
        }
    }

    @Nested
    class 에러_해결 {

        final ErrorResolvedDetector detector = new ErrorResolvedDetector();

        @Test
        void 빌드_명령이_실패하다가_수정_후_성공한_순간을_잡는다() {
            var events = timeline()
                    .command("cd frontend && npm run build", 2, "src/App.tsx(3,1): error TS2304: Cannot find name 'x'.")
                    .edit("frontend/src/App.tsx", "x", "y")
                    .command("cd frontend && npm run build", 0, "built in 152ms")
                    .build();

            assertThat(detector.detect(context(events))).singleElement().satisfies(h -> {
                assertThat(h.kind()).isEqualTo(HighlightKind.ERROR_RESOLVED);
                assertThat(h.title()).isEqualTo("에러 해결: npm run build");
                assertThat(h.description()).startsWith("'src/App.tsx(3,1): error TS2304: Cannot find name 'x'.' · 실패 1번");
                assertThat(h.details()).containsEntry("command", "npm run build");
            });
        }

        @Test
        void 테스트_명령과_조회_명령은_에러_해결로_보지_않는다() {
            var events = timeline()
                    .command("./gradlew test", 1, "FAILED")
                    .command("ls missing-dir", 2, "No such file")
                    .edit("A.java", "x", "y")
                    .command("./gradlew test", 0, "ok")
                    .command("ls missing-dir", 0, "")
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 다른_명령의_성공은_해결로_보지_않는다() {
            var events = timeline()
                    .command("npm run build", 1, "error")
                    .edit("a.ts", "x", "y")
                    .command("npm run lint", 0, "ok")
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }
    }

    @Nested
    class 명령_분류 {

        @Test
        void 테스트_명령을_알아본다() {
            assertThat(List.of("./gradlew test", "gradle check", "mvn -q verify", "pytest -x", "python -m pytest",
                    "npm test", "pnpm run test", "npx vitest run", "go test ./...", "cargo test", "dotnet test"))
                    .allMatch(CommandClassifier::isTest);
            assertThat(List.of("./gradlew bootRun", "npm run build", "ls test", "cat test.txt", "git commit -m test"))
                    .noneMatch(CommandClassifier::isTest);
        }

        @Test
        void 인자_속의_gradle_글자는_테스트_명령으로_보지_않는다() {
            // 실제 세션에서 나온 명령: 볼륨 이름 runfilm-gradle-cache 때문에 라벨이 깨졌던 사례
            String command = "docker run --rm -v \"E:/app/backend:/workspace\" -v runfilm-gradle-cache:/root/.gradle "
                    + "-w /workspace eclipse-temurin:21-jdk sh ./gradlew test --tests \"dev.runfilm.*\" --no-daemon";

            assertThat(CommandClassifier.isTest(command)).isTrue();
            assertThat(CommandClassifier.testLabel(command)).isEqualTo("gradlew test");
            assertThat(CommandClassifier.isTest("docker volume rm runfilm-gradle-cache")).isFalse();
            assertThat(CommandClassifier.testLabel("gradlew.bat test")).isEqualTo("gradlew.bat test");
        }

        @Test
        void 긴_실패_줄은_원인이_시작되는_곳부터_보여_준다() {
            String output = "Exit code 1\n"
                    + "docker : /workspace/src/test/java/dev/runfilm/ingest/git/GitHistoryReaderTest.java:232: error: cannot find symbol\n"
                    + "  symbol: method limit(int)";

            assertThat(Texts.failureReason(output)).isEqualTo("error: cannot find symbol");
            assertThat(Texts.failureReason("Exit code 1\nAuthServiceTest > login() FAILED"))
                    .isEqualTo("AuthServiceTest > login() FAILED");
            assertThat(Texts.failureReason("at com.example.very.long.package.name.Service.method(Service.java:10) "
                    + "java.lang.IllegalStateException: token expired"))
                    .isEqualTo("IllegalStateException: token expired");
            assertThat(Texts.failureReason("BUILD SUCCESSFUL")).isNull();
        }

        @Test
        void 빌드_실행_명령만_에러_키를_만든다() {
            assertThat(CommandClassifier.errorKey("cd app && NODE_ENV=prod npm run build -- --watch")).isEqualTo("npm run build");
            assertThat(CommandClassifier.errorKey("docker compose up --build -d")).isEqualTo("docker compose up");
            assertThat(CommandClassifier.errorKey("C:\\tools\\python.exe main.py")).isEqualTo("python main.py");
            assertThat(CommandClassifier.errorKey("grep -r foo .")).isNull();
            assertThat(CommandClassifier.errorKey("")).isNull();
        }
    }
}
