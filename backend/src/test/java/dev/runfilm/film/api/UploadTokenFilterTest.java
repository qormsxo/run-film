package dev.runfilm.film.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class UploadTokenFilterTest {

    static MockHttpServletResponse run(UploadTokenFilter filter, String method, String uri, String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (token != null) {
            request.addHeader(UploadTokenFilter.HEADER, token);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        if (chain.getRequest() != null) {
            response.setStatus(299); // 다음 단계로 넘어갔다는 표시
        }
        return response;
    }

    @Test
    void 토큰이_설정되면_업로드에_같은_토큰이_있어야_한다() throws Exception {
        UploadTokenFilter filter = new UploadTokenFilter("s3cret-upload");

        MockHttpServletResponse missing = run(filter, "POST", "/api/films", null);
        assertThat(missing.getStatus()).isEqualTo(401);
        assertThat(missing.getContentType()).startsWith("application/problem+json");
        assertThat(missing.getContentAsString()).contains("X-Upload-Token");

        assertThat(run(filter, "POST", "/api/films", "wrong").getStatus()).isEqualTo(401);
        assertThat(run(filter, "POST", "/api/films", "s3cret-upload").getStatus()).isEqualTo(299);
    }

    @Test
    void 업로드가_아닌_요청은_막지_않는다() throws Exception {
        UploadTokenFilter filter = new UploadTokenFilter("s3cret-upload");

        assertThat(run(filter, "GET", "/api/public/films/abcdefghjk", null).getStatus()).isEqualTo(299);
        assertThat(run(filter, "GET", "/api/films/1/jobs/1", null).getStatus()).isEqualTo(299);
        assertThat(run(filter, "GET", "/api/health", null).getStatus()).isEqualTo(299);
    }

    @Test
    void 토큰을_설정하지_않으면_누구나_업로드할_수_있다() throws Exception {
        UploadTokenFilter filter = new UploadTokenFilter("  ");

        assertThat(run(filter, "POST", "/api/films", null).getStatus()).isEqualTo(299);
    }
}
