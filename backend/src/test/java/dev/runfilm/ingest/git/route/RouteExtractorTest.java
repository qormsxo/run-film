package dev.runfilm.ingest.git.route;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class RouteExtractorTest {

    private final RouteExtractor extractor = new RouteExtractor();

    private List<String> keys(String file, String source) {
        return extractor.extract(file, source).stream().map(ApiRoute::key).toList();
    }

    @Test
    void 지원하는_확장자만_처리한다() {
        assertThat(extractor.supports("src/A.java")).isTrue();
        assertThat(extractor.supports("src/A.KT")).isTrue();
        assertThat(extractor.supports("app/main.py")).isTrue();
        assertThat(extractor.supports("web/routes.ts")).isFalse();
        assertThat(extractor.extract("README.md", "@GetMapping(\"/x\")")).isEmpty();
    }

    @Nested
    class Spring {

        @Test
        void 클래스_prefix와_메서드_매핑을_합친다() {
            String source = """
                    package demo;

                    @RestController
                    @RequestMapping("/api/users")
                    public class UserController {

                        @GetMapping
                        public List<User> list() { return List.of(); }

                        @GetMapping("/{id}")
                        public User get(@PathVariable long id) { return null; }

                        @PostMapping
                        public User create(@RequestBody User user) { return user; }

                        @DeleteMapping("/{id}")
                        public void delete(@PathVariable long id) { }
                    }
                    """;

            assertThat(keys("UserController.java", source)).containsExactly(
                    "GET /api/users",
                    "GET /api/users/{id}",
                    "POST /api/users",
                    "DELETE /api/users/{id}");
        }

        @Test
        void 라우트에_프레임워크와_파일_정보를_담는다() {
            List<ApiRoute> routes = extractor.extract("src/A.java", """
                    @RestController
                    class A {
                        @PutMapping("/a") void a() {}
                    }
                    """);

            assertThat(routes).containsExactly(new ApiRoute("PUT", "/a", RouteFramework.SPRING, "src/A.java"));
        }

        @Test
        void value_path_속성과_배열_표기를_읽는다() {
            String source = """
                    @RestController
                    @RequestMapping(path = "/v1")
                    public class A {
                        @GetMapping(value = "/a")
                        public String a() { return ""; }

                        @PatchMapping(path = {"/b", "/c"}, produces = "application/json")
                        public String bc() { return ""; }

                        @PutMapping({"/d"})
                        public String d() { return ""; }
                    }
                    """;

            assertThat(keys("A.java", source)).containsExactly(
                    "GET /v1/a", "PATCH /v1/b", "PATCH /v1/c", "PUT /v1/d");
        }

        @Test
        void RequestMapping의_method_속성을_읽고_없으면_ANY로_둔다() {
            String source = """
                    @Controller
                    public class Legacy {
                        @RequestMapping(value = "/old", method = RequestMethod.POST)
                        public String old() { return ""; }

                        @RequestMapping(value = "/both", method = {RequestMethod.GET, RequestMethod.HEAD})
                        public String both() { return ""; }

                        @RequestMapping("/any")
                        public String any() { return ""; }
                    }
                    """;

            assertThat(keys("Legacy.java", source)).containsExactly(
                    "POST /old", "GET /both", "HEAD /both", "ANY /any");
        }

        @Test
        void 여러_줄에_걸친_어노테이션과_다른_어노테이션이_섞여도_찾는다() {
            String source = """
                    @RequestMapping(
                            value = "/api/films",
                            produces = "application/json")
                    @Validated
                    @RestController
                    public final class FilmController {

                        @Operation(summary = "필름 생성 (괄호 ) 포함)")
                        @PostMapping(
                                consumes = "application/json"
                        )
                        @ResponseStatus(HttpStatus.CREATED)
                        public FilmResponse create() { return null; }
                    }
                    """;

            assertThat(keys("FilmController.java", source)).containsExactly("POST /api/films");
        }

        @Test
        void 주석과_문자열_안의_어노테이션은_무시한다() {
            String source = """
                    @RestController
                    public class A {
                        // @GetMapping("/commented")
                        /*
                         * @PostMapping("/block-commented")
                         */
                        private static final String DOC = "@DeleteMapping(\\"/in-string\\")";

                        @GetMapping("/real") // 실제 라우트
                        public String real() { return "http://example.com/@GetMapping"; }
                    }
                    """;

            assertThat(keys("A.java", source)).containsExactly("GET /real");
        }

        @Test
        void 문자열_리터럴이_아닌_경로는_표현식을_남긴다() {
            String source = """
                    @RestController
                    @RequestMapping(ApiPaths.FILMS)
                    public class A {
                        @GetMapping(ApiPaths.DETAIL)
                        public String detail() { return ""; }
                    }
                    """;

            assertThat(keys("A.java", source)).containsExactly("GET /${ApiPaths.FILMS}/${ApiPaths.DETAIL}");
        }

        @Test
        void 경로의_슬래시를_정규화한다() {
            String source = """
                    @RestController
                    @RequestMapping("/api/")
                    public class A {
                        @GetMapping("items/") public String a() { return ""; }
                        @GetMapping("/") public String b() { return ""; }
                    }
                    """;

            assertThat(keys("A.java", source)).containsExactly("GET /api/items", "GET /api");
        }

        @Test
        void 한_파일의_여러_클래스는_각자의_prefix를_쓴다() {
            String source = """
                    @RestController
                    @RequestMapping("/a")
                    class AController {
                        @GetMapping("/x") String x() { return ""; }
                    }

                    @RestController
                    class BController {
                        @GetMapping("/y") String y() { return ""; }
                    }
                    """;

            assertThat(keys("Controllers.java", source)).containsExactly("GET /a/x", "GET /y");
        }

        @Test
        void Kotlin_컨트롤러도_읽는다() {
            String source = """
                    @RestController
                    @RequestMapping("/api/highlights")
                    class HighlightController(private val service: HighlightService) {

                        @GetMapping
                        fun list(): List<HighlightResponse> = service.list()

                        @PatchMapping(value = ["/{id}", "/{id}/edit"])
                        fun update(@PathVariable id: Long) = service.update(id)

                        @RequestMapping("/legacy", method = [RequestMethod.PUT])
                        fun legacy() = Unit
                    }
                    """;

            assertThat(keys("HighlightController.kt", source)).containsExactly(
                    "GET /api/highlights",
                    "PATCH /api/highlights/{id}",
                    "PATCH /api/highlights/{id}/edit",
                    "PUT /api/highlights/legacy");
        }

        @Test
        void 매핑_어노테이션이_없으면_빈_목록() {
            assertThat(keys("Service.java", "public class Service { void run() {} }")).isEmpty();
        }
    }

    @Nested
    class FastApi {

        @Test
        void app_데코레이터를_읽는다() {
            String source = """
                    from fastapi import FastAPI

                    app = FastAPI(title="demo")

                    @app.get("/health")
                    def health():
                        return {"ok": True}

                    @app.post('/items', status_code=201)
                    async def create_item(item: Item):
                        return item
                    """;

            List<ApiRoute> routes = extractor.extract("app/main.py", source);

            assertThat(routes).containsExactly(
                    new ApiRoute("GET", "/health", RouteFramework.FASTAPI, "app/main.py"),
                    new ApiRoute("POST", "/items", RouteFramework.FASTAPI, "app/main.py"));
        }

        @Test
        void 같은_파일의_APIRouter_prefix를_붙인다() {
            String source = """
                    from fastapi import APIRouter

                    router = APIRouter(
                        prefix="/items",
                        tags=["items"],
                    )

                    @router.get("/")
                    async def list_items():
                        ...

                    @router.put(path="/{item_id}")
                    async def update_item(item_id: int):
                        ...
                    """;

            assertThat(keys("app/routers/items.py", source)).containsExactly(
                    "GET /items", "PUT /items/{item_id}");
        }

        @Test
        void api_route의_methods를_읽고_없으면_GET으로_둔다() {
            String source = """
                    from fastapi import APIRouter
                    users_router = APIRouter()

                    @users_router.api_route("/users/{uid}", methods=["GET", "patch"])
                    def user(uid: str): ...

                    @users_router.api_route("/ping")
                    def ping(): ...
                    """;

            assertThat(keys("users.py", source)).containsExactly(
                    "GET /users/{uid}", "PATCH /users/{uid}", "GET /ping");
        }

        @Test
        void 다른_파일에서_가져온_router도_이름으로_알아본다() {
            String source = """
                    from .deps import router

                    @router.delete("/films/{film_id}")
                    def delete_film(film_id: int): ...
                    """;

            assertThat(keys("films.py", source)).containsExactly("DELETE /films/{film_id}");
        }

        @Test
        void 라우터가_아닌_객체의_get_데코레이터와_주석_문자열은_무시한다() {
            String source = """
                    from functools import cache

                    @cache.get("/not-a-route")
                    def cached(): ...

                    # @app.get("/commented")
                    DOC = \"""
                    @app.get("/in-docstring")
                    \"""

                    app = FastAPI()

                    @app.get("/real")
                    def real(): ...
                    """;

            assertThat(keys("main.py", source)).containsExactly("GET /real");
        }
    }
}
