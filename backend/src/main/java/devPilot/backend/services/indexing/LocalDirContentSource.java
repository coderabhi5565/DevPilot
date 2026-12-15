package devPilot.backend.services.indexing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Reads a repository from a local checkout (e.g. a shallow git clone).
 * Skips the .git directory and symlinks; all other filtering is left to {@link CodeFileFilter}.
 */
public class LocalDirContentSource implements RepoContentSource {

    private final Path root;

    public LocalDirContentSource(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public List<FileEntry> listFiles() {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths
                    .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> root.relativize(p).toString().replace('\\', '/'))
                    .filter(rel -> !rel.startsWith(".git/"))
                    .sorted()
                    .map(rel -> new FileEntry(rel, size(root.resolve(rel))))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String readFile(String path) {
        Path file = root.resolve(path).normalize();
        try {
            // Real paths, so a symlink inside the checkout cannot point reads outside it.
            if (!file.startsWith(root) || !file.toRealPath().startsWith(root.toRealPath())) {
                return null;
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0L;
        }
    }
}
