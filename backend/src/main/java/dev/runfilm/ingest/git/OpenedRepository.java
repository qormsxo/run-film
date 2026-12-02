package dev.runfilm.ingest.git;

import java.io.IOException;
import java.nio.file.Path;

import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.util.FileUtils;

/**
 * 열린 저장소. bundle에서 풀어낸 임시 저장소라면 닫을 때 임시 디렉터리까지 지운다.
 * 반드시 try-with-resources로 닫는다.
 */
public final class OpenedRepository implements AutoCloseable {

    private final Repository repository;
    private final Path temporaryDirectory;

    OpenedRepository(Repository repository, Path temporaryDirectory) {
        this.repository = repository;
        this.temporaryDirectory = temporaryDirectory;
    }

    public Repository repository() {
        return repository;
    }

    @Override
    public void close() {
        repository.close();
        if (temporaryDirectory != null) {
            deleteQuietly(temporaryDirectory);
        }
    }

    static void deleteQuietly(Path directory) {
        try {
            FileUtils.delete(directory.toFile(), FileUtils.RECURSIVE | FileUtils.RETRY | FileUtils.SKIP_MISSING);
        } catch (IOException ignored) {
            // 임시 디렉터리 정리 실패는 분석 결과에 영향이 없다
        }
    }
}
