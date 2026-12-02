package dev.runfilm.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import org.eclipse.jgit.util.FileUtils;
import org.springframework.stereotype.Component;

/**
 * 업로드 원본을 로컬 디스크에 둔다. 경로: {@code <dir>/films/<filmId>/<uuid>-<정리한 파일 이름>}.
 * S3 같은 저장소로 바꿀 때는 같은 메서드를 가진 구현을 만든다.
 */
@Component
public class LocalFileStorage {

    private final Path root;

    public LocalFileStorage(StorageProperties properties) {
        this.root = properties.dir().toAbsolutePath().normalize();
    }

    /**
     * 스트림을 저장하면서 크기를 세고 SHA-256을 계산한다. 실제로 읽은 바이트가 {@code maxBytes}를 넘으면 지우고 예외를 던진다.
     * (multipart 크기 제한과 별개로, 저장 단계에서도 한 번 더 막는다)
     */
    public StoredFile store(long filmId, String originalName, InputStream in, long maxBytes) throws IOException {
        String key = "films/" + filmId + "/" + UUID.randomUUID() + "-" + safeName(originalName);
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        MessageDigest sha256 = sha256();
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (OutputStream out = Files.newOutputStream(target)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new FileTooLargeException(originalName + " 파일이 너무 큽니다 (최대 " + maxBytes / (1024 * 1024) + "MB)");
                }
                sha256.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(target);
            throw e;
        }
        return new StoredFile(key, total, HexFormat.of().formatHex(sha256.digest()));
    }

    public InputStream open(String key) throws IOException {
        return Files.newInputStream(resolve(key));
    }

    /** JGit처럼 파일 경로가 필요한 곳에 쓴다 */
    public Path localPath(String key) {
        return resolve(key);
    }

    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 필름의 원본 파일을 모두 지운다 */
    public void deleteFilm(long filmId) {
        try {
            FileUtils.delete(resolve("films/" + filmId).toFile(),
                    FileUtils.RECURSIVE | FileUtils.SKIP_MISSING | FileUtils.RETRY);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("저장소 밖의 경로입니다");
        }
        return path;
    }

    /** 경로 구분자·특수 문자를 없앤 파일 이름 (표시용 원래 이름은 DB에 따로 남는다) */
    static String safeName(String originalName) {
        String name = originalName == null ? "file" : originalName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.isBlank() || name.chars().allMatch(c -> c == '.')) {
            name = "file";
        }
        return name.length() > 100 ? name.substring(name.length() - 100) : name;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
