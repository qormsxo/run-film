package dev.runfilm.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class EditTokensTest {

    @Test
    void 토큰은_길고_매번_다르며_해시로만_확인한다() {
        String token = EditTokens.newToken();
        String hash = EditTokens.hash(token);

        assertThat(token).hasSize(43).doesNotContain("=", "+", "/");
        assertThat(hash).hasSize(64).isNotEqualTo(token);
        assertThat(EditTokens.matches(token, hash)).isTrue();
        assertThat(EditTokens.matches(EditTokens.newToken(), hash)).isFalse();
        assertThat(EditTokens.matches(null, hash)).isFalse();
        assertThat(EditTokens.matches("", hash)).isFalse();
    }

    @Test
    void slug는_헷갈리는_글자_없이_10자다() {
        Set<String> slugs = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String slug = EditTokens.newSlug();
            assertThat(slug).hasSize(10).doesNotContain("0", "O", "1", "l", "I");
            assertThat(EditTokens.looksLikeSlug(slug)).isTrue();
            slugs.add(slug);
        }
        assertThat(slugs).hasSize(1000);
        assertThat(EditTokens.looksLikeSlug("../../etc")).isFalse();
        assertThat(EditTokens.looksLikeSlug("abcdefghjkm")).isFalse();
        assertThat(EditTokens.looksLikeSlug(null)).isFalse();
    }
}
