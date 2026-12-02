package dev.runfilm.ingest.git;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.RepositoryCache;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.FetchResult;
import org.eclipse.jgit.transport.RefSpec;
import org.eclipse.jgit.transport.Transport;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.util.FS;
import org.springframework.stereotype.Component;

/** 로컬 저장소 경로나 업로드된 bundle 파일을 JGit 저장소로 연다. */
@Component
public class GitRepositoryOpener {

    private final GitIngestProperties properties;

    public GitRepositoryOpener(GitIngestProperties properties) {
        this.properties = properties;
    }

    /**
     * 로컬 저장소를 연다. 작업 디렉터리 또는 bare 저장소 경로를 받는다.
     * 상위 디렉터리로 올라가며 저장소를 찾지 않는다 (허용 범위 밖의 저장소를 열지 않기 위해).
     */
    public OpenedRepository openLocal(Path path) {
        if (properties.allowedRoots().isEmpty()) {
            throw new GitIngestException("로컬 저장소 경로 읽기가 꺼져 있습니다. runfilm.git.allowed-roots를 설정하세요.");
        }
        Path realPath = realPath(path)
                .orElseThrow(() -> new GitIngestException("경로를 찾을 수 없습니다: " + path));
        boolean allowed = properties.allowedRoots().stream()
                .map(GitRepositoryOpener::realPath)
                .flatMap(Optional::stream)
                .anyMatch(realPath::startsWith);
        if (!allowed) {
            throw new GitIngestException("허용되지 않은 경로입니다: " + path);
        }
        File gitDir = RepositoryCache.FileKey.resolve(realPath.toFile(), FS.DETECTED);
        if (gitDir == null) {
            throw new GitIngestException("git 저장소가 아닙니다: " + path);
        }
        try {
            Repository repository = new FileRepositoryBuilder()
                    .setGitDir(gitDir)
                    .setMustExist(true)
                    .build();
            return new OpenedRepository(repository, null);
        } catch (IOException e) {
            throw new GitIngestException("저장소를 열 수 없습니다: " + path, e);
        }
    }

    /**
     * {@code git bundle create <file> --all} 로 만든 bundle 파일을 임시 bare 저장소로 풀어서 연다.
     * 반환된 저장소를 닫으면 임시 디렉터리도 지워진다.
     */
    public OpenedRepository openBundle(Path bundleFile) {
        Objects.requireNonNull(bundleFile, "bundleFile");
        if (!Files.isRegularFile(bundleFile)) {
            throw new GitIngestException("bundle 파일을 찾을 수 없습니다: " + bundleFile.getFileName());
        }
        try {
            if (Files.size(bundleFile) > properties.maxBundleBytes()) {
                throw new GitIngestException("bundle 파일이 너무 큽니다 (최대 " + properties.maxBundleBytes() + " bytes)");
            }
        } catch (IOException e) {
            throw new GitIngestException("bundle 파일을 읽을 수 없습니다", e);
        }

        Path tempDir;
        try {
            tempDir = Files.createTempDirectory("runfilm-bundle-");
        } catch (IOException e) {
            throw new GitIngestException("임시 디렉터리를 만들 수 없습니다", e);
        }

        Repository repository = null;
        try {
            repository = FileRepositoryBuilder.create(tempDir.toFile());
            repository.create(true);
            fetchBundle(repository, bundleFile);
            return new OpenedRepository(repository, tempDir);
        } catch (IOException | URISyntaxException | RuntimeException e) {
            // JGit은 헤더가 깨진 bundle에 IllegalArgumentException 같은 unchecked 예외도 던진다
            if (repository != null) {
                repository.close();
            }
            OpenedRepository.deleteQuietly(tempDir);
            throw new GitIngestException("올바른 git bundle 파일이 아닙니다", e);
        }
    }

    private static void fetchBundle(Repository repository, Path bundleFile)
            throws IOException, URISyntaxException {
        URIish uri = new URIish(bundleFile.toAbsolutePath().toString());
        FetchResult result;
        try (Transport transport = Transport.open(repository, uri)) {
            result = transport.fetch(NullProgressMonitor.INSTANCE, List.of(new RefSpec("+refs/*:refs/*")));
        }
        if (result.getAdvertisedRefs().isEmpty()) {
            throw new IOException("bundle에 ref가 없습니다");
        }
        Ref head = result.getAdvertisedRef(Constants.HEAD);
        if (head != null && head.getObjectId() != null) {
            pointHeadTo(repository, head.getObjectId());
        }
    }

    /** bundle의 HEAD와 같은 커밋을 가리키는 브랜치가 있으면 HEAD를 그 브랜치에 연결하고, 없으면 커밋을 직접 가리킨다. */
    private static void pointHeadTo(Repository repository, ObjectId headId) throws IOException {
        for (Ref branch : repository.getRefDatabase().getRefsByPrefix(Constants.R_HEADS)) {
            if (headId.equals(branch.getObjectId())) {
                repository.updateRef(Constants.HEAD).link(branch.getName());
                return;
            }
        }
        RefUpdate update = repository.updateRef(Constants.HEAD, true);
        update.setNewObjectId(headId);
        update.forceUpdate();
    }

    private static Optional<Path> realPath(Path path) {
        try {
            return Optional.of(path.toRealPath());
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
