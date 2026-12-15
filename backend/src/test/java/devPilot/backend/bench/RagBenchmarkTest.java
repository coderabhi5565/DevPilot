package devPilot.backend.bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.encrypt.TextEncryptor;

import devPilot.backend.dto.CitationDto;
import devPilot.backend.entity.Repository;
import devPilot.backend.entity.User;
import devPilot.backend.repository.RepositoryRepository;
import devPilot.backend.repository.UserRepository;
import devPilot.backend.services.ai.ChatPromptBuilder;
import devPilot.backend.services.ai.CodeContextRetriever;
import devPilot.backend.services.ai.RagSettings;
import devPilot.backend.services.ai.RetrievedContext;
import devPilot.backend.services.indexing.IndexingService;
import devPilot.backend.services.indexing.LocalDirContentSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end RAG benchmark. Not part of the normal test run (tag "benchmark");
 * run it with benchmarks/run.sh, which passes:
 * -Dbench.root=&lt;benchmarks dir&gt; -Dbench.label=&lt;name&gt; -Dbench.gitSha=&lt;sha&gt;
 *
 * <p>Steps, all against the real application beans and database:
 * <ol>
 *   <li>Index every repo in repos.txt from its local clone via IndexingService.indexFromSource
 *       (same filter/chunk/embed/store path as the GitHub flow; only the file fetch differs).</li>
 *   <li>Ask every question in questions.json through CodeContextRetriever.retrieve and
 *       record the rank of the first ground-truth file, plus latency over several passes.</li>
 *   <li>Time-to-first-token: retrieval + prompt build + streamed LLM call until the first
 *       non-blank token, using the same components ChatService uses.</li>
 * </ol>
 * Raw results are written to benchmarks/results/&lt;label&gt;.json; report.py renders them.
 */
@Tag("benchmark")
@SpringBootTest
class RagBenchmarkTest {

    private static final long BENCH_GITHUB_USER_ID = -42L;

    @Autowired IndexingService indexingService;
    @Autowired CodeContextRetriever retriever;
    @Autowired ChatPromptBuilder promptBuilder;
    @Autowired ChatModel chatModel;
    @Autowired UserRepository userRepository;
    @Autowired RepositoryRepository repositoryRepository;
    @Autowired TextEncryptor tokenEncryptor;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired Environment env;
    @Autowired org.springframework.context.ApplicationContext applicationContext;

    @Test
    void runBenchmark() throws Exception {
        Path root = Path.of(System.getProperty("bench.root", "../benchmarks")).toAbsolutePath().normalize();
        String label = System.getProperty("bench.label", "adhoc");
        int passes = Integer.getInteger("bench.passes", 3);
        int ttftCount = Integer.getInteger("bench.ttftCount", 20);
        boolean skipIndex = Boolean.getBoolean("bench.skipIndex");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("label", label);
        out.put("gitSha", System.getProperty("bench.gitSha", "unknown"));
        out.put("timestamp", Instant.now().toString());
        out.put("config", config(passes));

        User user = benchUser();

        // 1. Index
        List<Map<String, Object>> repoRows = new ArrayList<>();
        Map<String, UUID> repoIds = new LinkedHashMap<>();
        List<String> specs = Files.readAllLines(root.resolve("repos.txt")).stream()
                .map(String::trim)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .toList();
        for (int i = 0; i < specs.size(); i++) {
            String fullName = specs.get(i).split("\\s+")[0];
            Path dir = root.resolve(".repos").resolve(fullName.substring(fullName.indexOf('/') + 1));
            Repository repo = benchRepo(user, fullName, -1000L - i);
            repoIds.put(fullName, repo.getId());

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("repo", fullName);
            row.put("commit", gitHead(dir));
            if (!skipIndex) {
                long t0 = System.nanoTime();
                indexingService.indexFromSource(repo, new LocalDirContentSource(dir));
                row.put("indexSeconds", (System.nanoTime() - t0) / 1e9);
            }
            Repository after = repositoryRepository.findById(repo.getId()).orElseThrow();
            row.put("filesTotal", after.getFilesTotal());
            row.put("chunks", after.getChunkCount());
            repoRows.add(row);
            System.out.printf("[bench] indexed %s files=%d chunks=%d%n",
                    fullName, after.getFilesTotal(), after.getChunkCount());
        }
        Map<String, Object> index = new LinkedHashMap<>();
        index.put("repos", repoRows);
        index.put("vectorRows", jdbc.queryForObject("select count(*) from vector_store", Long.class));
        out.put("index", index);

        // 2. Retrieval quality + latency
        JsonNode questions = json.readTree(root.resolve("questions.json").toFile());
        // Warm-up (model load, connection pool) — excluded from measurements.
        retriever.retrieve(repoIds.values().iterator().next(), "warm up");

        List<Map<String, Object>> qRows = new ArrayList<>();
        Map<String, List<Double>> latencies = new LinkedHashMap<>();
        Map<String, RetrievedContext> firstResult = new LinkedHashMap<>();
        List<Map<String, Object>> cachePerPass = new ArrayList<>();
        List<Double> loadPerPass = new ArrayList<>();
        for (int pass = 0; pass < passes; pass++) {
            long[] before = cacheCounters();
            for (JsonNode q : questions) {
                String id = q.get("id").asString();
                UUID repoId = repoIds.get(q.get("repo").asString());
                long t0 = System.nanoTime();
                RetrievedContext ctx = retriever.retrieve(repoId, q.get("question").asString());
                double ms = (System.nanoTime() - t0) / 1e6;
                latencies.computeIfAbsent(id, k -> new ArrayList<>()).add(ms);
                firstResult.putIfAbsent(id, ctx);
            }
            long[] after = cacheCounters();
            if (before != null && after != null) {
                cachePerPass.add(Map.of("pass", pass + 1,
                        "hits", after[0] - before[0], "misses", after[1] - before[1]));
            }
            loadPerPass.add(loadAverage());
        }
        for (JsonNode q : questions) {
            String id = q.get("id").asString();
            RetrievedContext ctx = firstResult.get(id);
            List<String> truth = new ArrayList<>();
            q.get("ground_truth").forEach(n -> truth.add(n.asString()));
            List<String> files = new ArrayList<>(new LinkedHashSet<>(
                    ctx.citations().stream().map(CitationDto::filePath).toList()));
            Integer rank = null;
            for (int i = 0; i < files.size(); i++) {
                if (truth.contains(files.get(i))) {
                    rank = i + 1;
                    break;
                }
            }
            long withLines = ctx.citations().stream()
                    .filter(c -> c.startLine() != null && c.endLine() != null).count();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("repo", q.get("repo").asString());
            row.put("kind", q.get("kind").asString());
            row.put("groundTruth", truth);
            row.put("retrievedFiles", files);
            row.put("rank", rank);
            row.put("latencyMs", latencies.get(id));
            row.put("citations", ctx.citations().size());
            row.put("citationsWithLines", withLines);
            qRows.add(row);
        }
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("questions", qRows);
        retrieval.put("loadAveragePerPass", loadPerPass);
        if (!cachePerPass.isEmpty()) {
            // RetrievalCache counts one lookup per cache read (embedding and/or result entry).
            retrieval.put("cachePerPass", cachePerPass);
        }
        out.put("retrieval", retrieval);

        // 3. Time to first token (retrieval + prompt + streamed LLM until first token)
        out.put("ttft", ttft(questions, repoIds, ttftCount));

        Path results = root.resolve("results");
        Files.createDirectories(results);
        Path file = results.resolve(label + ".json");
        json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), out);
        System.out.println("[bench] wrote " + file);
    }

    private Map<String, Object> ttft(JsonNode questions, Map<String, UUID> repoIds, int count) {
        boolean uniquePrefix = Boolean.parseBoolean(System.getProperty("bench.ttftUniquePrefix", "true"));
        try {
            // Warm-up with a realistic, full-size RAG prompt (excluded from samples), so the
            // first measured sample does not pay the model's cold-start / prompt-cache cost.
            JsonNode warm = questions.get(questions.size() - 1);
            long w0 = System.nanoTime();
            RetrievedContext warmCtx = retriever.retrieve(
                    repoIds.get(warm.get("repo").asString()), warm.get("question").asString());
            firstToken(promptBuilder.systemPrompt(warm.get("repo").asString()),
                    promptBuilder.userPrompt(warmCtx.contextText(), warm.get("question").asString()));
            double warmupMs = (System.nanoTime() - w0) / 1e6;

            // Every second question, so all repos are sampled (questions are grouped by repo).
            int stride = Math.max(1, questions.size() / Math.max(1, count));
            List<Map<String, Object>> samples = new ArrayList<>();
            for (int qi = 0; qi < questions.size() && samples.size() < count; qi += stride) {
                JsonNode q = questions.get(qi);
                String repoName = q.get("repo").asString();
                long t0 = System.nanoTime();
                RetrievedContext ctx = retriever.retrieve(repoIds.get(repoName), q.get("question").asString());
                double retrievalMs = (System.nanoTime() - t0) / 1e6;
                // A unique first line defeats Ollama's KV prefix reuse between consecutive prompts,
                // so every sample pays the full prompt evaluation and stages are comparable.
                // Without it TTFT depends on how much consecutive prompts happen to share.
                String system = (uniquePrefix ? "[request " + UUID.randomUUID() + "]\n" : "")
                        + promptBuilder.systemPrompt(repoName);
                String user = promptBuilder.userPrompt(ctx.contextText(), q.get("question").asString());
                firstToken(system, user);
                double ttftMs = (System.nanoTime() - t0) / 1e6;
                samples.add(Map.of("id", q.get("id").asString(), "retrievalMs", retrievalMs, "ttftMs", ttftMs,
                        "promptChars", system.length() + user.length()));
            }
            return Map.of("warmupMs", warmupMs, "uniquePrefix", uniquePrefix, "samples", samples);
        } catch (Exception e) {
            System.out.println("[bench] TTFT not measured: " + e.getMessage());
            return null;
        }
    }

    /** Streams a completion and returns as soon as the first non-blank token arrives (cancels the rest). */
    private String firstToken(String system, String user) {
        return ChatClient.builder(chatModel).build()
                .prompt().system(system).user(user)
                .stream().content()
                .filter(t -> t != null && !t.isBlank())
                .blockFirst();
    }

    /**
     * {hits, misses} from RetrievalCache if this commit has one, else null. Looked up by name and
     * reflection because this harness is also compiled into older commits that predate the cache.
     */
    private long[] cacheCounters() {
        try {
            Object cache = applicationContext.getBean("retrievalCache");
            return new long[] {
                (long) cache.getClass().getMethod("hits").invoke(cache),
                (long) cache.getClass().getMethod("misses").invoke(cache) };
        } catch (Exception e) {
            return null;
        }
    }

    /** 1-minute system load average, recorded so latency runs can be checked for contention. */
    private static double loadAverage() {
        return java.lang.management.ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
    }

    private Map<String, Object> config(int passes) {
        Map<String, Object> c = new LinkedHashMap<>();
        String emb = env.getProperty("spring.ai.model.embedding", "openai");
        String chat = env.getProperty("spring.ai.model.chat", "openai");
        c.put("embeddingProvider", emb);
        c.put("embeddingModel", "ollama".equals(emb)
                ? env.getProperty("spring.ai.ollama.embedding.model")
                : env.getProperty("spring.ai.openai.embedding.options.model"));
        c.put("chatProvider", chat);
        c.put("chatModel", "ollama".equals(chat)
                ? env.getProperty("spring.ai.ollama.chat.model")
                : env.getProperty("spring.ai.openai.chat.options.model"));
        c.put("topK", RagSettings.TOP_K_CHUNKS);
        c.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        c.put("cpus", Runtime.getRuntime().availableProcessors());
        c.put("retrievalPasses", passes);
        c.put("loadAverageAtStart", loadAverage());
        return c;
    }

    private User benchUser() {
        User user = userRepository.findByGithubId(BENCH_GITHUB_USER_ID).orElseGet(User::new);
        user.setGithubId(BENCH_GITHUB_USER_ID);
        user.setGithubUsername("devpilot-bench");
        user.setDisplayName("DevPilot Benchmark");
        user.setAccessToken(tokenEncryptor.encrypt("no-token-local-benchmark"));
        return userRepository.save(user);
    }

    private Repository benchRepo(User user, String fullName, long githubRepoId) {
        Repository repo = repositoryRepository.findByUserIdAndGithubRepoId(user.getId(), githubRepoId)
                .orElseGet(Repository::new);
        String[] parts = fullName.split("/", 2);
        repo.setUserId(user.getId());
        repo.setGithubRepoId(githubRepoId);
        repo.setOwner(parts[0]);
        repo.setName(parts[1]);
        repo.setFullName(fullName);
        repo.setDefaultBranch("main");
        repo.setUpdatedAt(Instant.now());
        return repositoryRepository.save(repo);
    }

    private static String gitHead(Path dir) {
        try {
            Process p = new ProcessBuilder("git", "-C", dir.toString(), "rev-parse", "HEAD").start();
            String sha = new String(p.getInputStream().readAllBytes()).trim();
            p.waitFor();
            return sha;
        } catch (Exception e) {
            return "unknown";
        }
    }
}
