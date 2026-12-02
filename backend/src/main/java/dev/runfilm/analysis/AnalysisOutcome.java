package dev.runfilm.analysis;

import java.util.List;
import java.util.Map;

import dev.runfilm.highlight.HighlightReel;
import dev.runfilm.ingest.git.GitCommit;
import dev.runfilm.ingest.timeline.TimelineEvent;

/** 저장 직전의 분석 결과. 모든 텍스트는 마스킹이 끝난 상태다. */
record AnalysisOutcome(List<TimelineEvent> timeline, List<GitCommit> commits, HighlightReel reel,
                       Map<String, Object> stats) {
}
