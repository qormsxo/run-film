package dev.runfilm.film.api;

import java.util.List;

import dev.runfilm.film.application.FilmQueryService;
import dev.runfilm.film.domain.Film;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** slug 링크로 누구나 보는 공개 필름. 편집 토큰, 원본 파일 이름, 내부 id는 내보내지 않는다. */
@RestController
@RequestMapping("/api/public/films")
public class PublicFilmController {

    static final int TURN_PREVIEW_MAX = 280;

    private final FilmQueryService queryService;
    private final JsonMapper json;

    public PublicFilmController(FilmQueryService queryService, JsonMapper json) {
        this.queryService = queryService;
        this.json = json;
    }

    @GetMapping("/{slug}")
    public ResponseEntity<FilmResponses.PublicFilm> get(@PathVariable String slug) {
        var found = queryService.publicFilm(slug);
        Film film = found.film();
        var highlights = found.highlights().stream()
                .map(h -> new FilmResponses.PublicHighlight(h.kind(), h.occurredAt(), h.title(), h.description(),
                        h.authorNote(), h.offsetSeconds(), h.durationSeconds(), parse(h.diffJson()), parse(h.detailsJson())))
                .toList();
        int totalSeconds = highlights.stream().mapToInt(FilmResponses.PublicHighlight::durationSeconds).sum();
        JsonNode stats = parse(film.statsJson());
        // 이야기로 요약한 필름은 대화 원문을 내보내지 않는다
        var turns = stats.has("story") ? List.<FilmResponses.PublicTurn>of() : found.turns().stream()
                .map(t -> new FilmResponses.PublicTurn(t.index(), t.occurredAt(), t.kind(), t.primaryType(),
                        t.primarySubtype(), t.approval(), preview(t.text()), t.pasted(), parse(t.labelsJson()),
                        t.highlighted()))
                .toList();
        var body = new FilmResponses.PublicFilm(film.slug(), film.title(), film.description(), film.status().name(),
                film.startedAt(), film.endedAt(), stats, totalSeconds, highlights, turns);

        // 분석이 끝난 필름은 잠깐 캐시해도 된다. 분석 중이면 상태가 바뀌므로 캐시하지 않는다.
        CacheControl cache = film.status() == Film.FilmStatus.READY
                ? CacheControl.maxAge(java.time.Duration.ofMinutes(1)).cachePublic()
                : CacheControl.noStore();
        return ResponseEntity.ok().cacheControl(cache).body(body);
    }

    /** 목록에는 앞부분만 보낸다. 전체 글은 하이라이트 details에 있다. */
    private static String preview(String text) {
        String flat = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return flat.length() <= TURN_PREVIEW_MAX ? flat : flat.substring(0, TURN_PREVIEW_MAX - 1) + "…";
    }

    private JsonNode parse(String text) {
        return json.readTree(text == null ? "{}" : text);
    }
}
