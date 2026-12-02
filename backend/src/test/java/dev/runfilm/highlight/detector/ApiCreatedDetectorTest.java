package dev.runfilm.highlight.detector;

import static dev.runfilm.highlight.TimelineBuilder.added;
import static dev.runfilm.highlight.TimelineBuilder.modified;
import static dev.runfilm.highlight.TimelineBuilder.route;
import static dev.runfilm.highlight.TimelineBuilder.timeline;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Test;

class ApiCreatedDetectorTest {

    static final String CONTROLLER = "src/main/java/demo/AuthController.java";
    static final String CONTROLLER_SOURCE = """
            @RestController
            @RequestMapping("/api/auth")
            class AuthController {
                @PostMapping("/login")
                String login() { return "ok"; }

                @PostMapping("/logout")
                String logout() { return "ok"; }
            }
            """;
    static final String PATCH = """
            diff --git a/x b/x
            @@ -1,3 +1,8 @@
             @RestController
             class AuthController {
            +    @PostMapping("/login")
            +    String login() { return "ok"; }
             }
            """;

    final ApiCreatedDetector detector = new ApiCreatedDetector();

    List<Highlight> detect(List<TimelineEvent> events) {
        return detector.detect(new DetectionContext(events, HighlightProperties.defaults(), new RouteExtractor()));
    }

    @Test
    void 커밋의_첫_라우트를_첫_API로_표시한다() {
        var events = timeline()
                .prompt("로그인 API 만들어 줘")
                .commit("feat: 로그인 API", List.of(modified(CONTROLLER, 2, 0, PATCH), added("README.md", 3)),
                        List.of(route("POST", "/api/auth/login", CONTROLLER)))
                .build();

        List<Highlight> highlights = detect(events);

        assertThat(highlights).singleElement().satisfies(h -> {
            assertThat(h.kind()).isEqualTo(HighlightKind.API_CREATED);
            assertThat(h.title()).isEqualTo("첫 API: POST /api/auth/login");
            assertThat(h.description()).startsWith("AuthController.java · 커밋 0000001 · feat: 로그인 API");
            assertThat(h.score()).isEqualTo(ApiCreatedDetector.FIRST_API_SCORE);
            assertThat(h.durationSeconds()).isEqualTo(12);
            assertThat(h.triggerIndex()).isEqualTo(1);
            assertThat(h.details()).containsEntry("first", true).containsEntry("framework", "SPRING");
            assertThat(h.diff().text()).isEqualTo("파일 2개 · +5 −0");
            assertThat(h.diff().excerpt()).contains("+    @PostMapping(\"/login\")");
        });
    }

    @Test
    void 이미_나온_라우트는_다시_세지_않고_새_라우트만_추가로_표시한다() {
        var events = timeline()
                .commit("feat: 로그인", List.of(added(CONTROLLER, 5)), List.of(route("POST", "/api/auth/login", CONTROLLER)))
                .commit("feat: 회원", List.of(added("UserController.java", 9)), List.of(
                        route("POST", "/api/auth/login", CONTROLLER),
                        route("GET", "/api/users", "UserController.java"),
                        route("POST", "/api/users", "UserController.java")))
                .build();

        List<Highlight> highlights = detect(events);

        assertThat(highlights).extracting(Highlight::title).containsExactly(
                "첫 API: POST /api/auth/login",
                "API 추가: GET /api/users 외 1개");
        assertThat(highlights.get(1).details()).containsEntry("first", false)
                .containsEntry("routes", List.of("GET /api/users", "POST /api/users"));
        assertThat(highlights.get(1).description()).contains("엔드포인트 2개 (GET /api/users, POST /api/users)");
        assertThat(highlights.get(1).score()).isEqualTo(ApiCreatedDetector.API_SCORE + 8);
    }

    @Test
    void 세션에서_파일을_쓴_순간을_커밋보다_먼저_잡고_커밋에서_중복으로_세지_않는다() {
        var builder = timeline()
                .prompt("로그인 API")
                .write(CONTROLLER, CONTROLLER_SOURCE);
        int writeIndex = builder.lastIndex() - 1;
        var events = builder
                .commit("feat: 로그인", List.of(added(CONTROLLER, 9)), List.of(
                        route("POST", "/api/auth/login", CONTROLLER),
                        route("POST", "/api/auth/logout", CONTROLLER)))
                .build();

        List<Highlight> highlights = detect(events);

        assertThat(highlights).singleElement().satisfies(h -> {
            assertThat(h.triggerIndex()).isEqualTo(writeIndex);
            assertThat(h.title()).isEqualTo("첫 API: POST /api/auth/login 외 1개");
            assertThat(h.description()).startsWith("AuthController.java 작성");
            assertThat(h.diff().approximate()).isTrue();
            assertThat(h.diff().excerpt()).contains("@PostMapping(\"/login\")");
        });
    }

    @Test
    void 거부된_파일_쓰기는_세지_않는다() {
        var events = timeline()
                .rejectedWrite(CONTROLLER, CONTROLLER_SOURCE)
                .build();

        assertThat(detect(events)).isEmpty();
    }

    @Test
    void 라우트가_없으면_하이라이트도_없다() {
        var events = timeline()
                .prompt("README 써 줘")
                .write("README.md", "# demo")
                .commit("docs", List.of(added("README.md", 1)))
                .build();

        assertThat(detect(events)).isEmpty();
    }
}
