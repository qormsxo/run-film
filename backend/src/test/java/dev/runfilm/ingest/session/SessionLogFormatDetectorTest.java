package dev.runfilm.ingest.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class SessionLogFormatDetectorTest {

    static Optional<SessionLogFormat> detect(String text) throws IOException {
        return SessionLogFormatDetector.detect(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void Claude_Code_로그() throws IOException {
        assertThat(detect("""
                {"type":"file-history-snapshot","messageId":"m","snapshot":{}}
                {"type":"user","uuid":"u1","sessionId":"s","message":{"role":"user","content":"hi"}}
                """)).contains(SessionLogFormat.CLAUDE_CODE);
    }

    @Test
    void Cursor_대화_기록() throws IOException {
        assertThat(detect("""
                {"role":"user","message":{"content":[{"type":"text","text":"hi"}]}}
                {"role":"assistant","message":{"content":[{"type":"text","text":"hello"}]}}
                {"type":"turn_ended","status":"success"}
                """)).contains(SessionLogFormat.CURSOR);
    }

    @Test
    void Codex_세션_로그() throws IOException {
        assertThat(detect("""
                {"timestamp":"2026-11-30T10:00:00.000Z","type":"session_meta","payload":{"id":"x","cwd":"/w"}}
                {"timestamp":"2026-11-30T10:00:01.000Z","type":"response_item","payload":{"type":"message","role":"user","content":[]}}
                """)).contains(SessionLogFormat.CODEX);
    }

    @Test
    void 알_수_없는_JSON_Lines() throws IOException {
        assertThat(detect("{\"a\":1}\n{\"b\":2}\n")).isEmpty();
    }

    @Test
    void BOM과_빈_줄을_건너뛴다() throws IOException {
        assertThat(detect("\uFEFF\n\n{\"role\":\"user\",\"message\":{}}\n")).contains(SessionLogFormat.CURSOR);
    }
}
