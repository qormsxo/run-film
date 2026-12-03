package dev.runfilm.highlight.narration;

/** 요약을 맡기는 AI 하나. 실패하면 예외를 던지고, 그러면 화면에 원문이 나온다. */
public interface SummaryClient {

    String complete(String instructions, String content, int maxTokens);

    default String summarize(String instructions, String content) {
        return complete(instructions, content, 300);
    }
}
