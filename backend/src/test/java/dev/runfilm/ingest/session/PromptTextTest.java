package dev.runfilm.ingest.session;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PromptTextTest {

    @Test
    void 여러_개의_붙여_넣은_글을_모은다() {
        PromptText text = PromptText.split("""
                둘 비교해 줘
                <pasted_content id="1">A안</pasted_content id="1">
                <pasted_content id="2">B안</pasted_content id="2">""");

        assertThat(text.ownText()).isEqualTo("둘 비교해 줘");
        assertThat(text.pastedText()).isEqualTo("A안\n\nB안");
        assertThat(text.pastedCount()).isEqualTo(2);
    }

    @Test
    void 붙여_넣은_글이_없으면_전체가_직접_쓴_글() {
        PromptText text = PromptText.split("  테스트 돌려 봐 ");

        assertThat(text.ownText()).isEqualTo("테스트 돌려 봐");
        assertThat(text.hasPasted()).isFalse();
    }
}
