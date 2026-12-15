package devPilot.backend.services.indexing;

import java.util.List;

/**
 * Where the indexer reads a repository's files from.
 *
 * <p>Production uses {@link devPilot.backend.services.github.GithubRepoContentSource}
 * (GitHub REST API). Benchmarks and tests use {@link LocalDirContentSource} so the
 * chunk/embed/store pipeline can be exercised without a GitHub token.
 */
public interface RepoContentSource {

    record FileEntry(String path, long sizeBytes) {
    }

    /** Every file (blob) in the repository, with repo-relative forward-slash paths. */
    List<FileEntry> listFiles();

    /** Full text content of one file, or null if it cannot be read. */
    String readFile(String path);
}
