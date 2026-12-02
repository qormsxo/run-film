package dev.runfilm.film.api;

import java.time.Instant;
import java.util.List;

import tools.jackson.databind.JsonNode;

/** 필름 API 응답 형식 */
public final class FilmResponses {

    private FilmResponses() {
    }

    /**
     * @param editToken 작업 상태 조회 등에 쓰는 편집 토큰. 이 응답에서만 한 번 보여 준다.
     * @param statusUrl 작업 상태 조회 주소 ({@code X-Edit-Token} 헤더 필요)
     * @param shareUrl  면접관에게 보내는 트레일러 화면 주소 (링크를 아는 사람은 누구나 볼 수 있다)
     * @param apiUrl    같은 내용의 공개 JSON API 주소
     */
    public record Created(long filmId, String slug, String editToken, long jobId, String statusUrl, String shareUrl,
                          String apiUrl) {
    }

    public record JobStatus(long jobId, long filmId, String status, String step, int progress, String error,
                            int attempts, Instant createdAt, Instant startedAt, Instant finishedAt, String shareUrl) {
    }

    public record PublicFilm(String slug, String title, String description, String status, Instant startedAt,
                             Instant endedAt, JsonNode stats, int totalSeconds, List<PublicHighlight> highlights,
                             List<PublicTurn> turns) {
    }

    /**
     * "전체 흐름" 목록의 한 줄: 사용자 메시지 하나와 그 분류.
     *
     * @param text        사용자가 직접 쓴 글 (앞부분만)
     * @param pasted      붙여 넣은 글이 있었나
     * @param approval    제안에 동의만 한 메시지
     * @param highlighted 하이라이트로 뽑혔나
     */
    public record PublicTurn(int index, Instant occurredAt, String kind, String primaryType, String primarySubtype,
                             boolean approval, String text, boolean pasted, JsonNode labels, boolean highlighted) {
    }

    public record PublicHighlight(String kind, Instant occurredAt, String title, String description, String authorNote,
                                  int offsetSeconds, int durationSeconds, JsonNode diff, JsonNode details) {
    }

    static String statusUrl(long filmId, long jobId) {
        return "/api/films/" + filmId + "/jobs/" + jobId;
    }

    static String apiUrl(String slug) {
        return "/api/public/films/" + slug;
    }
}
