package dev.runfilm.ingest.git;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.NullProgressMonitor;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.transport.BundleWriter;

/** 테스트용 git 저장소를 코드로 만든다. 시각을 직접 지정해서 결과가 항상 같게 한다. */
final class TestRepository implements AutoCloseable {

    static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final Path workTree;
    private final Git git;

    private TestRepository(Path workTree, Git git) {
        this.workTree = workTree;
        this.git = git;
    }

    static TestRepository init(Path dir) throws GitAPIException {
        Git git = Git.init().setDirectory(dir.toFile()).setInitialBranch("main").call();
        return new TestRepository(dir, git);
    }

    Path workTree() {
        return workTree;
    }

    Git git() {
        return git;
    }

    TestRepository write(String path, String content) throws IOException {
        Path file = workTree.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return this;
    }

    TestRepository writeBytes(String path, byte[] content) throws IOException {
        Path file = workTree.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, content);
        return this;
    }

    TestRepository move(String from, String to) throws IOException, GitAPIException {
        Path target = workTree.resolve(to);
        Files.createDirectories(target.getParent());
        Files.move(workTree.resolve(from), target);
        git.rm().addFilepattern(from).call();
        return this;
    }

    TestRepository delete(String path) throws GitAPIException {
        git.rm().addFilepattern(path).call();
        return this;
    }

    RevCommit commit(String message, Instant at) throws GitAPIException {
        git.add().addFilepattern(".").call();
        PersonIdent ident = new PersonIdent("Tester", "tester@example.com", at, KST);
        return git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).call();
    }

    /** {@code git bundle create <file> HEAD main} 과 같은 bundle을 만든다. */
    Path writeBundle(Path file, boolean includeHead) throws IOException {
        var repository = git.getRepository();
        BundleWriter writer = new BundleWriter(repository);
        writer.include(repository.exactRef(Constants.R_HEADS + "main"));
        if (includeHead) {
            writer.include(Constants.HEAD, repository.resolve(Constants.HEAD));
        }
        try (OutputStream out = Files.newOutputStream(file)) {
            writer.writeBundle(NullProgressMonitor.INSTANCE, out);
        }
        return file;
    }

    @Override
    public void close() {
        git.close();
    }
}
