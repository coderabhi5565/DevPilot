# DevPilot: extension report

For Abhinav Gupta. Private working document: resume material, interview prep and an honest list of what not to claim. Every number below comes from a script in `benchmarks/` that was actually run; raw output is in `benchmarks/results/`.

## 1. What the original had vs what was added

**Original project** (Aestheticsuraj234/devPilot, imported unchanged as commit `d55b3b5`): GitHub OAuth login with encrypted token storage, repo sync, async indexing (fixed 200-token windows, one GitHub API call per file), vector-only retrieval through Spring AI's `VectorStore` (OpenAI), SSE streaming chat with persisted sessions, and a Next.js client. It had no `application.properties` (so it could not start from a clean clone), one test (`contextLoads`), and no Redis or caching anywhere.

**Added in this fork** (the commits after the import, on `feat/rag-improvements`; commits that only record benchmark output are omitted):

| Commit | What it did |
|---|---|
| `7bc97e1` chore | Env-driven `application.properties` + `.env.example` (`.env` is gitignored) |
| `336b991` feat | Adds the Spring AI Ollama starter (provider selection by env var is in `7bc97e1`) |
| `d8706da` refactor | Indexing reads files through a `RepoContentSource` (GitHub or local checkout) |
| `fc28440` fix | Maven wrapper was not executable |
| `93dee53` docs | `docs/PROJECT_OVERVIEW.md`: architecture, flows, schema, weaknesses |
| `79de422` test | Benchmark harness, 40-question ground-truth set, report scripts |
| `15c0803` fix | Stop mutating the shared `RestClient.Builder` (user token left on a singleton; concurrent users could mix tokens); warn on truncated GitHub trees |
| `c326f48` docs | Corrected the description of that bug |
| `9dc0322` fix | Local file source no longer follows symlinks out of the checkout |
| `8e99610` test | Benchmarks run from a clean git worktree of an exact commit; better TTFT sampling |
| `1a6fa18` feat | Declaration-aware chunker with line-range metadata for citations |
| `78fd9fa`, `b86be03`, `f9dcb03`, `d699112`, `af2392f` chore/test/fix | Benchmark runner robustness, Postgres/Redis bound to localhost, prompt-size recording |
| `566dfa6` perf | Repo-scoped vector search on a generated, indexed `repo_id` column |
| `3f2b59f` test | Multi-tenant scale experiment for filtered vector search |
| `e9523ff` feat | Hybrid retrieval: Postgres full-text (GIN) + reciprocal rank fusion |
| `6ebde0e` test | Unit tests for keyword query, RRF, vector literal |
| `6709656` perf | Redis cache for query embeddings and retrieval results, evicted per repo on re-index |
| `578df1a` test | Redis cache round-trip, eviction and fail-open tests |
| `b4d732e` fix | File paths were not keyword-searchable; new `search_tsv` column |
| `e1e2467` perf | Re-index deletes by indexed `repo_id` instead of a whole-table jsonpath scan; delete failures now fail the run |
| `c659a1f` fix | Redis circuit breaker, serialization errors can't fail a request, retrieval settings in cache keys |

Tests went from 1 to 53 (all pass, 0 skipped, including `contextLoads`). The Phase 3 changes were reviewed by a separate reviewer agent, which found no correctness bugs and three should-fix items (path search, Redis fail-open, whole-table delete); all three were fixed in `b4d732e`, `c659a1f`, `e1e2467`.

## 2. Benchmark results: baseline vs final

**Setup.** 4 repos pinned by commit (`benchmarks/repos.txt`): itsdangerous 2.2.0, gin v1.10.0, express 4.21.2, flask 3.1.0; 481 indexable files. 40 questions (10 per repo, 20 conceptual, 20 identifier) each with 1 ground-truth file. Embeddings `nomic-embed-text` (768-d), chat `qwen3:4b` (thinking off), both via Ollama on one 10-core Apple Silicon laptop. Baseline = commit `fc28440` (original pipeline plus the benchmark seam); final = `af2392f`. Each run builds from a clean git worktree of that commit and re-indexes from scratch. Command: `./benchmarks/run.sh <label> <git-ref>`.

| Metric | Baseline `fc28440` | Final `af2392f` | How measured |
|---|---|---|---|
| Files indexed | 481 | 481 | `IndexingService.indexFromSource` over local clones |
| Chunks | 2,985 | 1,874 | rows in `vector_store` |
| Hit@1 | 0.450 | 0.550 | share of questions whose first ground-truth file is ranked 1st; identical in both repeat runs of each side |
| Hit@5 | 0.925 | 0.900 | same, rank ≤ 5 (file-level, after de-duplicating the 8 chunks); **slightly worse** |
| MRR | 0.639 | 0.695 | mean of 1/rank; repeat runs: 0.639 and 0.692 |
| Hit@5 conceptual / identifier | 0.900 / 0.950 | 0.900 / 0.900 | |
| Citations with line ranges | 0.0% (0 of 183) | 100.0% | citation metadata `startLine`/`endLine` present |
| Retrieval p50 / p95, first ask | 33.1 / 44.0 ms | 35.9 / 54.0 ms | wall time of `retrieve()` (embed + search), pass 1; no meaningful change (baseline repeat run: 37.5 / 53.4) |
| Retrieval p50 / p95, repeated ask | 30.8 / 36.9 ms | 0.7 / 1.3 ms, repeat run 0.8 / 1.5 | passes 2-3 over the same 40 questions; final is served from Redis |
| TTFT p50 / p95 | 1.1 / 4.0 s, repeat run 4.7 / 5.4 s | 6.6 / 8.3 s, repeat run 7.2 / 9.3 s | retrieval + prompt + first streamed token, in-process, 20 questions; **worse and noisy** |
| Index time, all 4 repos | 160.5 s, repeat run 98.2 s | 88.4 s, repeat run 89.3 s | sum of per-repo index time; baseline varied too much to claim a speedup |

**Where each improvement shows up** (one run each, same machine; `benchmarks/results/*.md`):

| Step | Hit@1 | Hit@5 | MRR | Note |
|---|---|---|---|---|
| Baseline | 0.450 | 0.925 | 0.639 | |
| + declaration-aware chunking (`1a6fa18`) | 0.600 | 0.850 | 0.706 | Hit@1 up, Hit@5 down: 8 larger chunks collapse into fewer distinct files (4.25 vs 4.58 on average) |
| + repo-scoped search (`566dfa6`) | 0.600 | 0.850 | 0.706 | identical, as expected with 4 repos in the table |
| + hybrid FTS + RRF (`e9523ff`) | 0.525 | 0.900 | 0.690 | Hit@5 recovers, Hit@1 drops |
| + Redis cache (`6709656`) | 0.550 | 0.900 | 0.707 | |
| Final (`af2392f`, after path-search fix) | 0.550 | 0.900 | 0.695 | |

**Multi-tenant filtered search** (`benchmarks/scale_filter.py`, `benchmarks/results/scale_filter.md`): the 4 repos' chunks plus 30 noisy copies of each under fake tenant ids, 92,535 rows, HNSW index like Spring AI's default. For each of the 40 questions, top-8 for the question's repo, recall against an exact scan:

| Query | Avg rows returned (of 8) | Queries with a full 8 | Recall@8 | p50 / p95 |
|---|---|---|---|---|
| Original (jsonpath filter on json metadata, HNSW) | 1.20 | 0% | 0.141 | 1.13 / 2.63 ms |
| Repo-scoped (`repo_id` btree) | 8.00 | 100% | 1.000 | 1.69 / 2.21 ms |

This is a synthetic stress test (duplicated, noised chunks), not production traffic. The fixed query was *not* faster; the original was quick because it returned almost nothing. In this run the planner used the btree plus a sort, not HNSW, for the scoped query.

## 3. Resume bullets (Amazon SDE intern)

Use only these numbers. Pick three.

1. Diagnosed and fixed multi-tenant vector-search failure in a Spring Boot/pgvector RAG service: a post-HNSW jsonpath filter returned 1.2 of 8 results on average (recall@8 0.14) at 92K rows; a generated, btree-indexed `repo_id` column with pgvector iterative scans returned 8 of 8 (recall@8 1.00), verified by a reproducible scale experiment against exact search.
2. Built hybrid code retrieval (Postgres `tsvector`/GIN full-text + vector search merged with reciprocal rank fusion) and a declaration-aware chunker that records line ranges; on a 40-question, 4-repo benchmark, the full set of changes raised Hit@1 from 0.45 to 0.55 and MRR from 0.639 to 0.695 (Hit@5 0.925 to 0.900), hybrid retrieval raised Hit@5 from 0.850 to 0.900 over chunking alone, and citations with line ranges went from 0% to 100%.
3. Added a Redis cache for query embeddings and retrieval results with per-repo SCAN/UNLINK eviction on re-index and a circuit breaker so the service degrades to uncached when Redis is down; repeated-question retrieval p50 fell from 30.8 ms to 0.7 ms. Grew test coverage from 1 to 53 tests and built a one-command benchmark harness that measures any git commit from a clean worktree.

Bullet 3's cache speedup applies only to a repeated question. Do not write "improved latency" or "reduced time to first token" (see section 5). Its real-world hit rate was not measured.

## 4. Interview questions

**1. Walk me through a chat question.**
`ChatService.streamReply` checks the session belongs to the user and the repo is `READY`, and saves the user message. `CodeContextRetriever.retrieve` checks the Redis result cache; on a miss it embeds the question (also cached per embedding model), runs a repo-scoped vector search and a full-text search, and fuses them with RRF into 8 chunks. `ChatPromptBuilder` builds the prompt and `ChatStreamHandler` streams tokens over SSE, then saves the assistant message with its citations. Weakness: the reply is stored only when the stream finishes, so a dropped connection stores nothing.

**2. Why did filtered vector search break with many repos, and what did you do?**
Spring AI applies the repo filter as a jsonpath predicate on a `json` column after the HNSW scan, and HNSW returns only about `ef_search` (default 40) candidates. If most belong to other repos, few or none survive. `VectorStoreSchemaInitializer` adds a generated `repo_id` column with a btree index, and `ChunkSearchRepository` filters on it with `SET LOCAL hnsw.iterative_scan = strict_order` (pgvector 0.8) so the scan continues until `LIMIT` rows match. The experiment is `benchmarks/scale_filter.py`: recall@8 0.141 before, 1.000 after, at 92,535 synthetic rows. Caveats: it is synthetic, the script uses `ef_search = 40` while production uses 80, and the planner chose btree + sort rather than HNSW for the fixed query.

**3. How does hybrid search work, and why RRF?**
`CodeContextRetriever.search` takes the top 40 from vector search and the top 40 from full-text search (`ts_rank_cd`), and `RankFusion.fuse` scores each chunk `sum(1/(60 + rank))` over the lists it appears in, returning the top 8. RRF uses only ranks, so I don't have to normalize cosine distance against `ts_rank_cd`, and there is one constant instead of weights to tune. The cost is that it ignores score margins. Measured effect: Hit@5 0.850 to 0.900 but Hit@1 0.600 to 0.525 (chunking-only vs hybrid, before the path-search fix), so it is a recall-for-precision trade on this question set, not a clean win.

**4. How is the full-text index built for code?**
`search_tsv` is a stored generated column: `to_tsvector('simple', text)` plus a version where camelCase boundaries get a space (`ClientIP` also indexes `client`, `ip`) plus a version with `/ . _ -` turned into spaces (so `lib/router/layer.js` indexes `layer`). `simple` does no stemming or stop-word removal, which suits identifiers. A GIN index covers it. `KeywordQuery` splits the question the same way, drops stop words, and ORs the terms so `ts_rank_cd` does the ranking; it emits only `[a-z0-9 |]`, so there is no tsquery injection. I found the path-splitting gap from a reviewer's finding, not by myself first.

**5. How does the chunker split, and how are line ranges computed?**
`CodeChunker` finds declaration lines (`def`, `class`, `function`, `func`, `impl`, markdown headings, and so on) at indentation up to 4, pulls each boundary up over attached comments and decorators, cuts there, and greedily packs blocks up to 1,500 characters (splitting oversize blocks at blank lines, then by line count). Ranges are 0-based and end-exclusive internally; `startLine = start + 1`, `endLine = end`. They are stored as metadata and `CitationMapper` reads them, so they never depend on parsing text. It is regex-based, not AST-based, so unusual layouts can split badly. Eleven unit tests check contiguity, header/metadata agreement and boundary rules.

**6. How does the cache work, and how does invalidation work?**
`RetrievalCache` stores embeddings under `devpilot:emb:<model>:<sha256>` (7 days) and results under `devpilot:ret:<repoId>:<settings>:<sha256>` (1 hour). `IndexingService.indexFromSource` calls `evictRepo` (SCAN on `devpilot:ret:<repoId>:*`, then UNLINK) at the start and end of a re-index. Known gap: a chat request that read the half-built index can write its result after the final eviction and keep it up to an hour; a per-repo generation number in the key would close this without SCAN. I did not measure the real hit rate.

**7. What if Redis is down?**
Every call is a try/catch, so an error is a cache miss. After any failure a circuit breaker skips Redis for 30 s (`app.cache.failure-cooldown`), so a hung Redis costs one 250 ms read timeout per window (up to the 500 ms connect timeout for an unreachable host) rather than several per request; only the closed-to-open transition logs a warning. A failed eviction logs at ERROR because it can leave stale results. The breaker is per process, and the hung-Redis case is tested only against a dead port, not a real hang.

**8. How would you scale indexing to 10,000 repos?**
Today: `@Async` on a 2-4 thread pool with a 50-slot queue (`AppConfig`), one Postgres node, one GitHub call per file with a fixed 50 ms sleep, and no durable queue or retry. I would add an `index_jobs` table claimed with `SELECT ... FOR UPDATE SKIP LOCKED` by separate workers, per-token GitHub rate limiting, batched embedding calls, and partition `vector_store` by `repo_id`. None of this is implemented. One related bug I found by reading and did not fix: if the executor rejects a task, the repo stays `INDEXING` forever.

**9. How did you measure quality and what are the limits?**
`RagBenchmarkTest` indexes pinned repos through the production `indexFromSource` path (only the file source differs), asks 40 questions through `CodeContextRetriever.retrieve`, and computes file-level Hit@k and MRR; `report.py` renders it and `run.sh` builds each commit from a clean worktree. Limits: 40 questions, one ground-truth file each, so one question moves Hit@5 by 0.025; file-level scoring; local models; TTFT is in-process (no HTTP/SSE) and was disturbed by another process using the same Ollama server; one machine; the questions were drafted by an assistant and spot-checked, not written independently.

**10. What was the `RestClient.Builder` bug, and how did you prove it?**
`GithubApiClient.client()` called `baseUrl()` and `defaultHeader("Authorization", ...)` directly on the injected, application-wide builder. In Spring Framework 7, `defaultHeader` replaces the value (I checked the jar), so headers don't pile up, but the last user's token stays on the shared builder, and two concurrent requests can interleave between `defaultHeader` and `build()`. The fix is `restClientBuilder.clone()`. `GithubApiClientTest.getRepoTree_leavesSharedBuilderUntouched` builds an unrelated request from the same builder after a call and asserts no `Authorization` header; I confirmed it fails with the fix reverted and passes with it. The race itself is argued from the code, not reproduced.

## 5. What failed and what you should not claim

- **Time to first token got worse, and the measurement is unreliable.** Baseline TTFT p50 was 1.1 s in one run and 4.7 s in an identical repeat; final was 6.6 s and 7.2 s. Prompts are larger because chunks are bigger (mean 10,591 vs 6,798 characters, +56%; median 10,826 vs 6,726, +61%; prompt size was only recorded in the baseline repeat run and both final runs), and a benchmark from another session ran against the same Ollama server during these runs. Claim nothing about TTFT, except that larger chunks make prompts larger.
- **Hit@5 went down** (0.925 to 0.900, one question), and Hit@1 and MRR went up. Say "improved top-1 accuracy and MRR", not "improved retrieval" in general. Per repo, express is weakest (Hit@5 0.700).
- **The question set is small and not independent.** 40 questions, drafted by an assistant from the repos' code, then checked by reading; they favor the code's own vocabulary. Differences of one or two questions are noise.
- **Ran with local models only.** OpenAI embeddings and chat were never run (no API key), so nothing here says how OpenAI behaves.
- **The GitHub API path was never exercised end to end.** There was no OAuth app, so login, repo sync, GitHub-based indexing and the real SSE endpoint were not run. Indexing for the benchmark used local clones through the same filter, chunker, embedding and storage code. The backend was started and its auth gate checked (`/api/auth/me` returns 401; `/oauth2/authorization/github` redirects to GitHub), and the Next.js client was not started or changed.
- **The scale experiment is synthetic** (duplicated, noised chunks). The fix is real and the failure mode is real, but "1.2 of 8" is not a production measurement. Don't say "at scale" or "in production".
- **Cache numbers describe a repeated question.** 0.7 ms is Redis returning a stored result. Production hit rate is unknown.
- **No distributed-systems claim.** It is one Postgres, one Redis, one app process. The circuit breaker and cache eviction are the nearest things; don't describe the system as distributed or horizontally scaled.
- **Index time:** no speedup claim; the baseline took 160.5 s once and 98.2 s once.
- **Known unfixed issues** (see `docs/PROJECT_OVERVIEW.md` §8): stuck `INDEXING` after executor rejection, CSRF disabled with cookie sessions, raw exception messages returned to clients, no conversation history sent to the model, stale-cache window during re-index.
- **Process caveats.** Early benchmark runs and the scale experiment wrote data into the `devpilot` database of the shared `devpilot-postgres` container (users row with `github_id = -42`, repositories with negative `github_repo_id`, vector rows, and a temporary `scale_vs` table that was dropped); later runs used a separate container on port 5434. Another Claude session, working in `/Users/abhinavgupta/Downloads/Devpilot`, pushed 3 commits to `origin/main` (Flyway-managed schema, a root `PROJECT_OVERVIEW.md`, its own `application.properties`). Those overlap with this work, so this work was pushed to `feat/rag-improvements` and not merged. A trial merge has one textual conflict (`docker-compose.yml`), but the schema approaches (Flyway migrations vs startup DDL for `repo_id`/`search_tsv`) need a deliberate decision before merging.
- **Attribution.** The project is based on Aestheticsuraj234/devPilot. Describe it as "extended", with your own commits listed in section 1; do not present the original architecture, OAuth flow or UI as your work.
