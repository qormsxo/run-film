package dev.runfilm.highlight;

import java.util.List;

/**
 * 2분 분량으로 고른 하이라이트 묶음.
 *
 * @param highlights     시간순. 각 항목의 offsetSeconds가 필름 안 시작 시점이다.
 * @param totalSeconds   전체 길이
 * @param candidateCount 탐지기가 찾은 후보 수 (고르기 전)
 * @param narrated       LLM 등 외부 narrator가 제목·설명을 다시 썼으면 true
 * @param summary        프로젝트 전체 요약 (만든 API, 테스트 실행)
 */
public record HighlightReel(List<Highlight> highlights, int totalSeconds, int candidateCount, boolean narrated,
                            ProjectSummary summary) {

    public HighlightReel {
        highlights = List.copyOf(highlights);
    }
}
