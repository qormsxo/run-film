package dev.runfilm.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFileStorageTest {

    @TempDir
    Path root;

    LocalFileStorage storage() {
        return new LocalFileStorage(new StorageProperties(root, false));
    }

    static InputStream text(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void 저장하면서_크기와_SHA256을_계산한다() throws Exception {
        StoredFile stored = storage().store(7, "session.jsonl", text("abc"), 100);

        assertThat(stored.sizeBytes()).isEqualTo(3);
        assertThat(stored.sha256()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(stored.key()).startsWith("films/7/").endsWith("-session.jsonl");
        try (InputStream in = storage().open(stored.key())) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("abc");
        }
    }

    @Test
    void 실제로_읽은_바이트가_상한을_넘으면_지우고_거부한다() {
        assertThatThrownBy(() -> storage().store(7, "big.jsonl", text("x".repeat(101)), 100))
                .isInstanceOf(FileTooLargeException.class);

        assertThat(root.resolve("films/7")).isEmptyDirectory();
    }

    @Test
    void 파일_이름의_경로_조작을_없앤다() throws Exception {
        StoredFile stored = storage().store(1, "../../../etc/passwd", text("x"), 10);

        assertThat(stored.key()).startsWith("films/1/").endsWith("-passwd");
        assertThat(LocalFileStorage.safeName("..\\..\\win.ini")).isEqualTo("win.ini");
        assertThat(LocalFileStorage.safeName("세션 로그.jsonl")).isEqualTo("_____.jsonl");
        assertThat(LocalFileStorage.safeName("..")).isEqualTo("file");
        assertThat(LocalFileStorage.safeName(null)).isEqualTo("file");
    }

    @Test
    void 저장소_밖의_키는_거부한다() {
        assertThatThrownBy(() -> storage().open("../outside.txt")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 필름의_파일을_모두_지운다() throws Exception {
        storage().store(3, "a.jsonl", text("a"), 10);
        storage().store(3, "b.jsonl", text("b"), 10);

        storage().deleteFilm(3);

        assertThat(root.resolve("films/3")).doesNotExist();
        assertThat(Files.exists(root)).isTrue();
    }
}
