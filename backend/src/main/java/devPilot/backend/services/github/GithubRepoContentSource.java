package devPilot.backend.services.github;

import java.util.List;
import java.util.Map;

import devPilot.backend.services.indexing.RepoContentSource;

/**
 * Reads a repository through the GitHub REST API: one recursive tree call,
 * then one Contents API call per file, pausing between files to respect rate limits.
 */
public class GithubRepoContentSource implements RepoContentSource {

    private final GithubApiClient api;
    private final GitHubRateLimiter rateLimiter;
    private final String token;
    private final String owner;
    private final String repo;
    private final String branch;

    public GithubRepoContentSource(
            GithubApiClient api,
            GitHubRateLimiter rateLimiter,
            String token,
            String owner,
            String repo,
            String branch) {
        this.api = api;
        this.rateLimiter = rateLimiter;
        this.token = token;
        this.owner = owner;
        this.repo = repo;
        this.branch = branch;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<FileEntry> listFiles() {
        Map<String, Object> tree = api.getRepoTree(token, owner, repo, branch);
        if (tree == null || tree.get("tree") == null) {
            return List.of();
        }
        List<Map<String, Object>> entries = (List<Map<String, Object>>) tree.get("tree");
        return entries.stream()
                .filter(entry -> "blob".equals(String.valueOf(entry.get("type"))))
                .map(entry -> new FileEntry(
                        String.valueOf(entry.get("path")),
                        entry.get("size") instanceof Number n ? n.longValue() : 0L))
                .toList();
    }

    @Override
    public String readFile(String path) {
        try {
            return api.getFileContent(token, owner, repo, path);
        } finally {
            rateLimiter.pause();
        }
    }
}
