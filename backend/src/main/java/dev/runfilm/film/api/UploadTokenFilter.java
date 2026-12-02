package dev.runfilm.film.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 공개 서버에서 아무나 업로드하지 못하게 막는다. {@code runfilm.upload.required-token}이 설정돼 있으면
 * {@code POST /api/films}에 같은 값의 {@code X-Upload-Token} 헤더가 있어야 한다.
 *
 * <p>컨트롤러가 아니라 필터에서 확인한다: Spring이 multipart 본문을 파싱해 임시 파일로 받기 전에 거절해야
 * 토큰 없는 큰 요청이 서버 디스크·CPU를 쓰지 않는다.
 */
@Component
public class UploadTokenFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Upload-Token";
    private static final Logger log = LoggerFactory.getLogger(UploadTokenFilter.class);

    private final byte[] requiredToken;

    public UploadTokenFilter(@Value("${runfilm.upload.required-token:}") String requiredToken) {
        this.requiredToken = requiredToken == null || requiredToken.isBlank()
                ? null
                : requiredToken.strip().getBytes(StandardCharsets.UTF_8);
        if (this.requiredToken == null) {
            log.warn("runfilm.upload.required-token이 비어 있어 누구나 업로드할 수 있습니다. 공개 서버에서는 설정하세요.");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return requiredToken == null
                || !"POST".equals(request.getMethod())
                || !"/api/films".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader(HEADER);
        if (given != null && MessageDigest.isEqual(given.strip().getBytes(StandardCharsets.UTF_8), requiredToken)) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("""
                {"type":"about:blank","title":"업로드할 수 없습니다","status":401,\
                "detail":"이 서버에 업로드하려면 X-Upload-Token 헤더가 필요합니다.","instance":"/api/films"}""");
    }
}
