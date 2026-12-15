package devPilot.backend.services.indexing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalDirContentSourceTest {

    @TempDir
    Path tempDir;

    private Path root;

    private void writeFile(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private void createRepoLayout() throws IOException {
        root = Files.createDirectories(tempDir.resolve("repo"));
        writeFile(root.resolve("a.py"), "print('hi')\n");
        writeFile(root.resolve("sub/b.go"), "package main\n");
        writeFile(root.resolve(".git/config"), "[core]\n\tbare = false\n");
    }

    @Test
    void listFilesReturnsSortedForwardSlashPathsWithSizesAndSkipsGitDir() throws IOException {
        createRepoLayout();
        LocalDirContentSource source = new LocalDirContentSource(root);

        List<RepoContentSource.FileEntry> files = source.listFiles();

        assertThat(files).extracting(RepoContentSource.FileEntry::path)
                .containsExactly("a.py", "sub/b.go");
        assertThat(files).extracting(RepoContentSource.FileEntry::sizeBytes)
                .containsExactly(
                        Files.size(root.resolve("a.py")),
                        Files.size(root.resolve("sub/b.go")));
        assertThat(files.get(0).sizeBytes()).isEqualTo("print('hi')\n".getBytes(StandardCharsets.UTF_8).length);
        assertThat(files.get(1).sizeBytes()).isEqualTo("package main\n".getBytes(StandardCharsets.UTF_8).length);
        assertThat(files).noneMatch(f -> f.path().startsWith(".git/") || f.path().contains("\\"));
    }

    @Test
    void readFileReturnsContent() throws IOException {
        createRepoLayout();
        LocalDirContentSource source = new LocalDirContentSource(root);

        assertThat(source.readFile("a.py")).isEqualTo("print('hi')\n");
        assertThat(source.readFile("sub/b.go")).isEqualTo("package main\n");
    }

    @Test
    void readFileReturnsNullForMissingFile() throws IOException {
        createRepoLayout();
        LocalDirContentSource source = new LocalDirContentSource(root);

        assertThat(source.readFile("does-not-exist.txt")).isNull();
    }

    @Test
    void readFileBlocksPathTraversalOutsideRoot() throws IOException {
        createRepoLayout();
        writeFile(tempDir.resolve("outside.txt"), "secret");
        LocalDirContentSource source = new LocalDirContentSource(root);

        assertThat(source.readFile("../outside.txt")).isNull();
        assertThat(source.readFile("sub/../../outside.txt")).isNull();
    }

    @Test
    void symlinksPointingOutsideTheCheckoutAreNotListedOrRead(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createDirectories(tmp.resolve("repo"));
        java.nio.file.Path secret = java.nio.file.Files.writeString(tmp.resolve("secret.txt"), "top secret");
        java.nio.file.Files.writeString(root.resolve("a.py"), "x = 1\n");
        java.nio.file.Files.createSymbolicLink(root.resolve("link.txt"), secret);

        LocalDirContentSource source = new LocalDirContentSource(root);

        org.assertj.core.api.Assertions.assertThat(source.listFiles())
                .extracting(RepoContentSource.FileEntry::path).containsExactly("a.py");
        org.assertj.core.api.Assertions.assertThat(source.readFile("link.txt")).isNull();
    }
}
