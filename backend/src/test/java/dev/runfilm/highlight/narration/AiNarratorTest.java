package dev.runfilm.highlight.narration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import dev.runfilm.highlight.Highlight;
import dev.runfilm.highlight.HighlightKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AiNarratorTest {

    final JsonMapper json = JsonMapper.builder().build();
    final AtomicReference<String> received = new AtomicReference<>();
    final AtomicReference<String> auth = new AtomicReference<>();
    HttpServer server;
    int status = 200;
    String content = "{}";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/accounts/acc/ai/v1/chat/completions", exchange -> {
            received.accumulateAndGet(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), (a, b) -> a == null ? b : a + "\n" + b);
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = json.writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    Narration narrate(String saw, String asked) {
        Highlight highlight = Highlight.candidate(HighlightKind.CORRECTION, Instant.EPOCH, "t", "d", null, 1, 0,
                List.of(0), Map.of("saw", List.of(Map.of("kind", "AI_MESSAGE", "text", saw)),
                        "asked", Map.of("kind", "PROMPT", "text", asked)));
        return new AiNarrator(new CloudflareSummaryClient(new CloudflareProperties(
                "http://localhost:" + server.getAddress().getPort(), "acc", "test-token", "m", Duration.ofSeconds(5))))
                .narrate(highlight, List.of());
    }

    static String longText(String text) {
        return text + " " + "그리고 다른 부분도 같이 봐 줘. ".repeat(6);
    }

    @Test
    void 긴_글은_AI의_말과_개발자의_말을_따로_요약한다() {
        content = "오류가 나면 되돌리라고 함";

        Narration result = narrate(longText("주문 코드를 만들었습니다"), longText("재고만 빠지잖아. 되돌려"));

        assertThat(result.sawSummary()).isEqualTo("오류가 나면 되돌리라고 함");
        assertThat(result.askedSummary()).isEqualTo("오류가 나면 되돌리라고 함");
        assertThat(auth.get()).isEqualTo("Bearer test-token");
        assertThat(received.get().split("\n")).hasSize(2)
                .noneMatch(r -> r.contains("주문 코드를 만들었습니다") && r.contains("재고만 빠지잖아"));
    }

    @Test
    void 짧은_말은_요약하지_않는다() {
        Narration result = narrate("주문 코드를 만들었습니다", "아니 비용면에서 무료인걸로");

        assertThat(result.askedSummary()).isNull();
        assertThat(received.get()).isNull();
    }

    @Test
    void 지어낸_이름이_있는_요약은_버린다() {
        content = "OrderService.java를 고치라고 함";

        assertThat(narrate("", longText("되돌려")).askedSummary()).isNull();
        assertThat(narrate("", longText("OrderService.java 되돌려")).askedSummary()).isNotNull();
    }

    @Test
    void 요약_검사() {
        assertThat(SummaryGuard.accept("테스트 12개를 돌림", "테스트 512개")).isNull();
        assertThat(SummaryGuard.accept("테스트 12개를 돌림", "테스트 12개")).isNotNull();
        assertThat(SummaryGuard.accept("A.java를 고침", "src/A.java 수정")).isNotNull();
        assertThat(SummaryGuard.accept("웹앱을 보여주는 웹앱", "웹앱")).isNull();
        assertThat(SummaryGuard.accept("修正함", "수정")).isNull();
        assertThat(SummaryGuard.accept("함".repeat(201), "수정")).isNull();
    }

    @Test
    void 서버_오류면_예외를_던져_원문을_쓰게_한다() {
        status = 404;
        assertThatThrownBy(() -> narrate("", longText("되돌려"))).hasMessageContaining("404");
    }

    @Test
    void 하루_한도를_넘으면_예외를_던진다() {
        status = 429;
        assertThatThrownBy(() -> narrate("", longText("되돌려"))).hasMessageContaining("429")
                .hasMessageNotContaining("test-token");
    }

    @Test
    void 계정이나_토큰이_없으면_시작할_때_실패한다() {
        assertThatThrownBy(() -> new CloudflareSummaryClient(new CloudflareProperties(null, "", "", null, null)))
                .hasMessageContaining("CLOUDFLARE_AI_TOKEN");
    }
}
