package dev.runfilm.film.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import dev.runfilm.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * 실제 톰캣으로 크기 제한을 확인한다 (MockMvc는 multipart 크기 제한을 거치지 않는다).
 * 작은 제한값을 따로 주므로 별도 컨텍스트로 뜬다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.servlet.multipart.max-file-size=16KB",
        "spring.servlet.multipart.max-request-size=32KB",
        "runfilm.upload.max-session-log-size=4KB",
        "runfilm.upload.max-total-size=8KB",
        "runfilm.analysis.resume-on-startup=false"
})
@Import(TestcontainersConfiguration.class)
class UploadLimitsIntegrationTest {

    @LocalServerPort
    int port;

    ResponseEntity<String> upload(String... sizedFiles) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("title", "크기 제한");
        int i = 0;
        for (String sized : sizedFiles) {
            byte[] content = jsonl(Integer.parseInt(sized));
            String filename = "s" + (i++) + ".jsonl";
            body.add("sessionLogs", new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return filename;
                }
            });
        }
        return RestClient.create("http://localhost:" + port).post()
                .uri("/api/films")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .onStatus(status -> true, (request, response) -> { })
                .toEntity(String.class);
    }

    /** 대략 {@code bytes} 크기의 JSON Lines */
    static byte[] jsonl(int bytes) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < bytes) {
            sb.append("{\"type\":\"custom-title\",\"customTitle\":\"padding padding padding\"}\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void 제한_안의_업로드는_받는다() {
        ResponseEntity<String> response = upload("1000");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    }

    @Test
    void 세션_로그_파일_하나가_제한을_넘으면_413() {
        ResponseEntity<String> response = upload("6000");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getHeaders().getContentType().toString()).contains("application/problem+json");
        assertThat(response.getBody()).contains("세션 로그 하나는 최대");
    }

    @Test
    void 여러_파일의_합계가_제한을_넘으면_413() {
        ResponseEntity<String> response = upload("3000", "3000", "3000");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getBody()).contains("업로드 전체 크기는 최대");
    }

    @Test
    void multipart_제한을_넘으면_컨트롤러에_닿기_전에_413() {
        ResponseEntity<String> response = upload("40000");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getBody()).contains("업로드 크기 제한을 넘었습니다");
    }
}
