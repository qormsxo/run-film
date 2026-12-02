package dev.runfilm.highlight.detector;

import java.util.List;

import dev.runfilm.highlight.Highlight;

/**
 * 타임라인에서 한 종류의 하이라이트 후보를 찾는다.
 * 새 기준을 추가할 때는 이 인터페이스를 구현한 {@code @Component}를 만들면 엔진이 자동으로 쓴다.
 */
public interface HighlightDetector {

    List<Highlight> detect(DetectionContext context);
}
