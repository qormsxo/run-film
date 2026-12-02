package dev.runfilm.highlight.detector;

import static dev.runfilm.highlight.TimelineBuilder.added;
import static dev.runfilm.highlight.TimelineBuilder.deleted;
import static dev.runfilm.highlight.TimelineBuilder.modified;
import static dev.runfilm.highlight.TimelineBuilder.renamed;
import static dev.runfilm.highlight.TimelineBuilder.timeline;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import dev.runfilm.highlight.HighlightProperties;
import dev.runfilm.ingest.git.route.RouteExtractor;
import dev.runfilm.ingest.timeline.TimelineEvent;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class CommitDetectorsTest {

    static DetectionContext context(List<TimelineEvent> events) {
        return new DetectionContext(events, HighlightProperties.defaults(), new RouteExtractor());
    }

    @Nested
    class 큰_리팩터링 {

        final LargeRefactorDetector detector = new LargeRefactorDetector();

        @Test
        void 기존_코드를_많이_고친_커밋을_잡는다() {
            var events = timeline()
                    .commit("서비스 계층 분리", List.of(
                            modified("src/FilmService.java", 120, 90),
                            modified("src/FilmController.java", 30, 40),
                            added("src/FilmQueryService.java", 60)))
                    .build();

            assertThat(detector.detect(context(events))).singleElement().satisfies(h -> {
                assertThat(h.kind()).isEqualTo(HighlightKind.LARGE_REFACTOR);
                assertThat(h.title()).isEqualTo("큰 리팩터링: 서비스 계층 분리");
                assertThat(h.description()).isEqualTo("파일 3개 · +210 −130 · 커밋 0000001");
                assertThat(h.details()).containsEntry("changedLines", 340)
                        .containsEntry("reasons", List.of("DELETION_RATIO"));
                assertThat(h.diff().topFiles()).first()
                        .extracting(f -> f.path()).isEqualTo("src/FilmService.java");
                assertThat(h.score()).isGreaterThan(LargeRefactorDetector.BASE_SCORE);
            });
        }

        @Test
        void 추가만_많은_기능_커밋은_리팩터링이_아니다() {
            var events = timeline()
                    .commit("feat: 하이라이트 탐지", List.of(added("src/A.java", 300), modified("src/B.java", 100, 5)))
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 커밋_메시지가_리팩터링이면_추가가_많아도_잡는다() {
            var events = timeline()
                    .commit("refactor: 탐지기를 전략 패턴으로", List.of(added("src/A.java", 250)))
                    .build();

            assertThat(detector.detect(context(events))).singleElement()
                    .satisfies(h -> assertThat(h.details()).containsEntry("reasons", List.of("COMMIT_MESSAGE")));
        }

        @Test
        void 파일을_여러_개_옮긴_커밋을_잡는다() {
            var events = timeline()
                    .commit("패키지 이동", List.of(
                            renamed("src/a/A.java", "src/core/A.java", 70, 2),
                            renamed("src/a/B.java", "src/core/B.java", 70, 2),
                            renamed("src/a/C.java", "src/core/C.java", 70, 2)))
                    .build();

            assertThat(detector.detect(context(events))).singleElement().satisfies(h -> {
                assertThat(h.details()).containsEntry("renamedFiles", 3).containsEntry("reasons", List.of("RENAMES"));
                assertThat(h.description()).contains("이름 변경 3개");
            });
        }

        @Test
        void 잠금_파일과_빌드_산출물은_줄_수에서_뺀다() {
            var events = timeline()
                    .commit("refactor: 의존성 정리", List.of(
                            modified("package-lock.json", 3000, 2500),
                            modified("frontend/dist/index.js", 900, 800),
                            modified("src/App.tsx", 10, 10)))
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }

        @Test
        void 기준_줄_수보다_작으면_잡지_않는다() {
            var events = timeline()
                    .commit("refactor: 이름 정리", List.of(modified("src/A.java", 50, 50)))
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }
    }

    @Nested
    class 새_모듈 {

        final NewModuleDetector detector = new NewModuleDetector();

        @Test
        void 첫_커밋의_최상위_디렉터리를_모듈로_본다() {
            var events = timeline()
                    .commit("init", List.of(
                            added("backend/build.gradle.kts", 30),
                            added("backend/src/App.java", 10),
                            added("frontend/package.json", 20),
                            added("frontend/src/main.tsx", 15),
                            added("README.md", 5)))
                    .build();

            assertThat(detector.detect(context(events))).singleElement().satisfies(h -> {
                assertThat(h.kind()).isEqualTo(HighlightKind.NEW_MODULE);
                assertThat(h.title()).isEqualTo("새 모듈: backend, frontend");
                assertThat(h.description()).startsWith("backend/ 파일 2개, frontend/ 파일 2개 · 커밋 0000001");
                assertThat(h.details()).containsEntry("modules", List.of("backend", "frontend")).containsEntry("files", 4);
                assertThat(h.diff().filesChanged()).isEqualTo(4);
            });
        }

        @Test
        void 기존_디렉터리_안에_새로_생긴_가장_바깥_디렉터리를_모듈로_본다() {
            String base = "backend/src/main/java/dev/runfilm/";
            var events = timeline()
                    .commit("init", List.of(added(base + "App.java", 10), added(base + "common/Util.java", 10)))
                    .commit("feat: 세션 파서", List.of(
                            added(base + "ingest/claudecode/Parser.java", 200),
                            added(base + "ingest/claudecode/Result.java", 30),
                            modified(base + "App.java", 2, 0)))
                    .build();

            List<Highlight> highlights = detector.detect(context(events));

            assertThat(highlights).hasSize(2);
            assertThat(highlights.get(1).title()).isEqualTo("새 모듈: …/runfilm/ingest");
            assertThat(highlights.get(1).details()).containsEntry("modules", List.of(base + "ingest"));
        }

        @Test
        void 파일이_적거나_생성물_디렉터리면_모듈로_보지_않는다() {
            var events = timeline()
                    .commit("init", List.of(added("src/A.java", 10), added("src/B.java", 10)))
                    .commit("one file", List.of(added("docs/adr/0001.md", 20)))
                    .commit("deps", List.of(added("node_modules/x/index.js", 10), added("node_modules/y/index.js", 10)))
                    .build();

            assertThat(detector.detect(context(events))).extracting(Highlight::triggerIndex).containsExactly(0);
        }

        @Test
        void 삭제된_파일은_모듈을_만들지_않는다() {
            var events = timeline()
                    .commit("init", List.of(added("README.md", 1)))
                    .commit("cleanup", List.of(deleted("old/A.java", 10), deleted("old/B.java", 10)))
                    .build();

            assertThat(detector.detect(context(events))).isEmpty();
        }
    }
}
