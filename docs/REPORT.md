# DevPilot — what was added, and what was measured

All numbers come from the files in `benchmarks/results/`, produced by `benchmarks/run.sh` through the real backend beans. Nothing here is estimated. Where something could not be run, it says so.

## 1. Original vs. added

**The original project** (imported as commit `d55b3b5`, by Aestheticsuraj234): Spring Boot + Next.js app with GitHub OAuth login, repository sync, asynchronous indexing into pgvector, RAG chat over SSE with citation chips, OpenAI as the only AI provider. See [PROJECT_OVERVIEW.md](PROJECT_OVERVIEW.md) for the code-level walkthrough.

**Added in this repository** (commits after `d55b3b5`, grouped):

| Area | What | Commits |
|---|---|---|
| Free/local AI | Ollama embeddings (`nomic-embed-text`) and chat; provider chosen by env vars; OpenAI kept working | `336b991`, `53b4d93` |
| Config | env-driven `application.properties`, `.env.example`, `.env` ignored, Redis in compose, session cookie name fixed so logout clears it | `7bc97e1`, `a101b0d`, `b38773d` |
| Schema | Flyway migrations V1–V6 (app tables; `vector_store` at the configured dimension; per-repo embedding-model column; chat indexes; `repo_id` + full-text columns); startup guard that refuses to run on a dimension mismatch without touching data | `53b4d93`, `bedfea5`, `162ddd0` |
| Chunking | declaration-aware chunker (functions/classes/headings) with `// File: path (lines a-b)` header and line-range metadata → citations carry lines | `970547e` |
| Retrieval | hybrid: vector search + Postgres full-text (`tsvector` + GIN), fused with reciprocal rank fusion (k=60); indexed `repo_id` column for repo scoping | `0c5227d`, `2188e98`, `162ddd0`, `e13b81c` |
| Redis cache | query embeddings (TTL 7 d) and retrieval results (TTL 1 h); evicted per repo when it is re-indexed; fails open with a circuit breaker | `c639aa1`, `d4e3c94` |
| Bug fixes | shared `RestClient.Builder` mutation in the GitHub client; symlinks followed out of a local checkout | `95fc6d2`, `b7f61e7` |
| Testing | 53 backend tests (chunker, keyword query, RRF, cache incl. eviction/fail-open, GitHub client, context load) | `1f198d0`, `f2306cf`, others |
| Benchmarks | harness that indexes and queries through the real beans (no OAuth, no browser), 40 questions, per-commit clean-worktree runs, multi-tenant filter experiment | `79de422`, `d3d1374`, `56aff86`, `8f9cb93`, `19870d2` |

## 2. How each number is measured

Harness: `backend/src/test/java/devPilot/backend/bench/RagBenchmarkTest.java`; report renderer: `benchmarks/report.py`.

- **Corpus**: 4 repos pinned to tags/commits in `benchmarks/repos.txt` (flask 3.1.0, itsdangerous 2.2.0, gin v1.10.0, express 4.21.2), shallow-cloned, indexed from the local checkout through `IndexingService.indexFromSource` (same filter → chunk → embed → store path as the GitHub flow; only the file fetch differs). 481 files.
- **Questions**: 40 (`benchmarks/questions.json`), 10 per repo, 20 conceptual + 20 identifier, each with ground-truth file(s). The file was committed once (`79de422`) before any retrieval change and has not been edited since. No questions were added.
- **Hit@k / MRR**: retrieved chunks → de-duplicated file paths in rank order; rank = position of the first ground-truth file; Hit@k = share with rank ≤ k; MRR = mean of 1/rank (0 if missing). Top-K = 8 chunks. This is file-level, not line-level, correctness.
- **Retrieval latency**: wall time of `retrieve()` (query embedding + search), 3 passes over the 40 questions after one warm-up call. "First ask" = pass 1; "repeated ask" = passes 2–3. With the cache on, pass 1 is all misses and passes 2–3 are all hits by construction.
- **Cache hit rate**: `RetrievalCache` hit/miss counters read per pass.
- **Time to first token (TTFT)**: for 20 questions, time from the start of retrieval to the first non-blank streamed token from the chat model, using the same retriever, prompt builder and `ChatModel` as `ChatService`. It **excludes** HTTP/SSE transport.
- **Hardware/models**: one Apple Silicon laptop (10 CPUs), Ollama `nomic-embed-text` (768-d, dimension confirmed against the Ollama API), chat `qwen2.5-coder:7b`. Labelled everywhere as "local Ollama on a laptop".
- **Isolation**: each stage was built from a clean git worktree of its commit and indexed into a freshly created database; Redis was flushed before each run.
- **Two runs per stage.** Run A (no suffix) started at load average 2.3–5.0 with TTFT prompts not made unique. Run B (`-r2`) made TTFT prompts unique (see §5) but other processes on the machine pushed the load average to 8–21 during the later stages, so **Run B's latencies are unreliable**; its quality numbers are valid. Latency figures below are Run A unless stated.

## 3. Baseline vs. final

| Metric | Baseline | Final | How measured |
|---|---|---|---|
| Hit@1 | 0.450 | 0.550 – 0.575 | §2; two runs (B / A) |
| Hit@5 | 0.925 | 0.900 | same |
| MRR | 0.639 | 0.695 – 0.707 | same |
| Citations with line ranges | 0.0% (0/183) | 100% (320/320) | citations with both `startLine` and `endLine` |
| Chunks for 481 files | 2,985 | 1,874 | `vector_store` rows |
| Total index time, 4 repos | 62.7 s (A) / 83.8 s (B) | 69.7 s (A) / 103.1 s (B) | sum of per-repo indexing wall time; not an improvement, varies with machine load |
| Retrieval p50 / p95, first ask | 27.6 / 43.0 ms | 24.2 / 30.0 ms | Run A, cache cold |
| Retrieval p50 / p95, repeated ask | 39.4 / 42.8 ms | 0.5 / 0.9 ms | Run A; baseline has no cache |
| Cache hit rate | n/a | 0% (pass 1), 100% (passes 2–3) | by construction of a repeated-query run |
| TTFT p50 (`qwen2.5-coder:7b`, unique prompts) | 7.0 s | 11.5 s | Run B; load average 4.6 → 7.7 at start, so indicative only |
| Median prompt size in the TTFT flow | 6,773 chars | 10,873 chars | larger chunks and header lines |

Baseline quality is identical in both runs (0.450 / 0.925 / 0.639). Final varies by one question (Hit@1 0.550 vs 0.575): a 40-question set cannot resolve differences of ±0.025.

### Step by step (Run A unless noted)

| Stage | Hit@1 | Hit@5 | MRR | Retrieval p50 first / repeated (ms) |
|---|---|---|---|---|
| Baseline (`fc28440`) | 0.450 | 0.925 | 0.639 | 27.6 / 39.4 |
| + declaration-aware chunking (`970547e`) | 0.600 | 0.850 | 0.706 | 24.8 / 31.6 |
| + hybrid retrieval, RRF (`0c5227d`) | 0.550 (B: 0.525) | 0.900 | 0.703 (B: 0.690) | 23.1 / 35.2 |
| + Redis cache disabled (final code, `CACHE_ENABLED=false`) | 0.550 | 0.900 | 0.692 (B: 0.699) | 27.0 / 31.5 |
| + Redis cache on (final) | 0.575 (B: 0.550) | 0.900 | 0.707 (B: 0.695) | 24.2 / **0.5** |

Honest reading: chunking raised Hit@1 and MRR and added line-range citations, but **lowered Hit@5** (0.925 → 0.850). Hybrid recovered Hit@5 to 0.900 but gave back some Hit@1. Net versus baseline: Hit@1 +0.10 to +0.125, MRR +0.056 to +0.068, Hit@5 −0.025. The cache does not change which chunks are returned; the small differences between the last two rows are run-to-run noise.

### Per repository (Hit@1 / Hit@5 / MRR)

| Repo | Baseline | Final, Run A | Final, Run B |
|---|---|---|---|
| expressjs/express | 0.100 / 0.800 / 0.375 | 0.400 / 0.700 / 0.533 | 0.400 / 0.700 / 0.533 |
| gin-gonic/gin | 0.600 / 0.900 / 0.733 | 0.500 / 0.900 / 0.667 | 0.500 / 0.900 / 0.667 |
| pallets/flask | 0.500 / 1.000 / 0.690 | 0.600 / 1.000 / 0.728 | 0.600 / 1.000 / 0.728 |
| pallets/itsdangerous | 0.600 / 1.000 / 0.758 | 0.800 / 1.000 / 0.900 | 0.700 / 1.000 / 0.850 |

Express: Hit@1 improved (0.10 → 0.40) but Hit@5 fell (0.80 → 0.70) because `express-10` went from rank 3 to no hit. Gin Hit@1 fell (0.60 → 0.50).

### The questions with no hit

Three questions never retrieve a ground-truth file in any stage: `express-01` (truth `lib/router/layer.js`; retrieves test files and an example), `express-02` (truth `lib/router/route.js`; retrieves `test/app.head.js` and other tests) and `gin-10` (truth `path.go`; retrieves test files). Hybrid retrieval did not fix them. In the final configuration `express-10` is also a miss, so four questions have no hit. Test files that mention the same concepts outrank the implementing file; no test-file demotion or reranking exists. I did not tune for them.

## 4. Redis cache

Same final code, cache off vs. on (Run A, load average ≈ 2.5): repeated-ask retrieval p50 **31.5 → 0.5 ms** (p95 49.1 → 0.9 ms). Per-pass hit rate: pass 1 0% (0/80 lookups: embedding and result entries), passes 2 and 3 100% (40/40; a result hit skips the embedding lookup). Run B shows the same shape under heavy load (miss p50 63.2 ms, hit 1.5–1.9 ms). Eviction on re-index (`IndexingService` calls `RetrievalCache.evictRepo` before and after indexing) and fail-open behaviour are covered by `RetrievalCacheTest`.

Limits: this is a repeated-query benchmark, so the hit rate says nothing about real traffic. TTFT is dominated by the chat model, not retrieval, so a cache hit saves only ~25 ms of a multi-second TTFT.

## 5. Investigation: why was "repeat" (37 ms) slower than "cold" (22 ms)?

**What I found: it is not a property of the code, and I could not isolate a mechanism.**

- In the originally recorded baseline (no cache) the per-pass p50 was 22.4 → 33.9 → 38.5 ms. I reproduced a rise in some runs (baseline Run A 27.6 → 39.8 → 39.0; chunking 24.8 → 32.2 → 30.2) but **not in others** (baseline Run B 34.4 → 35.7 → 31.9).
- Isolated components do not show it: Ollama query embedding alone was 20.0 / 16.9 / 18.2 ms p50 over three passes of the 40 questions (and 20.3 vs 20.4 ms for the same query first/last 10 times); the pgvector search alone was 3.4–3.8 ms (indexed `repo_id`) or 6.9–8.3 ms (jsonpath filter) per pass with no pass effect. Those two sum to roughly the pass-1 number.
- A six-pass run with the cache off under heavy load (load average ≈ 15) flipped the sign: pass 1 p50 45.2 ms, passes 2–6 30–35 ms (`results/passes6.json`).

So the direction depends on machine conditions. These runs show it follows machine state, not repetition: the per-pass system load average is now recorded in `results/*.json` and printed by `report.py`. What I cannot say is *which* system effect (e.g. CPU/GPU power state, other processes) causes the ~10 ms shift in quiet runs. Do not cite "37 ms vs 22 ms" as a code characteristic.

A second, related artefact I did find and fix: TTFT was bimodal (0.3–1.8 s vs 5–13 s) in Run A because Ollama reuses its KV cache when consecutive prompts share a long prefix; with the Redis cache on, repeated questions produced identical prompts. TTFT prompts now start with a unique nonce (`bench.ttftUniquePrefix`, default true), which is why Run A's TTFT numbers (e.g. final 1.2–1.5 s p50) must not be used.

## 6. Scale experiment (synthetic, labelled as such)

`benchmarks/scale_filter.py`: 92,535 rows (30 noisy copies of each chunk across simulated tenants), filtered top-8 search. The original jsonpath filter on json metadata used the HNSW index but returned on average **1.2 of 8 rows (recall 0.141 vs exact)**, because HNSW applies the filter after the index scan. The indexed `repo_id` query returned 8 of 8 with recall 1.000 at p50 1.69 ms (exact scan: 5.85 ms). This confirms weak spot 8 in PROJECT_OVERVIEW. It is a synthetic multi-tenant set, not a real workload; on the 4-repo benchmark corpus the effect is not visible.

## 7. Resume bullets (measured numbers only)

Embedding model for all of them: **Ollama `nomic-embed-text` (768-d)**, local, no API cost. Chat model where mentioned: `qwen2.5-coder:7b`.

1. Added declaration-aware code chunking with line-range metadata to a Spring Boot/pgvector RAG assistant, taking citations with line ranges from 0% to 100% (320/320) and Hit@1 from 0.45 to 0.55–0.58 and MRR from 0.64 to 0.70–0.71 on a 40-question, 4-repo ground-truth benchmark (nomic-embed-text, 768-d).
2. Implemented hybrid retrieval (Postgres full-text + pgvector fused with reciprocal rank fusion) and a Redis cache for query embeddings and results; repeated-query retrieval p50 fell from 31.5 ms to 0.5 ms with a 100% hit rate on a repeated-query run, and a synthetic 92.5k-row test showed the repo-scoped query returning 8/8 results versus 1.2/8 for the original filter.
3. Built a reproducible benchmark harness that indexes and queries through the real services (no OAuth or browser), builds each commit from a clean git worktree, and records per-pass load average and cache hit rate; migrated the schema to Flyway with a fail-fast embedding-dimension guard and 53 automated tests.

## 8. Likely interview questions (answers from the code)

1. **Why reciprocal rank fusion instead of adding scores?** Cosine distance and `ts_rank_cd` are on different scales. `RankFusion` (k = 60, `RankFusion.DEFAULT_K`) uses only ranks, so no score normalisation is needed. `CodeContextRetriever.search` takes 40 candidates from each list and fuses them to the top 8.
2. **How does the chunker decide where to split?** `CodeChunker` finds declaration boundary lines (functions, types, members; variable-style declarations only at column 0), pulls each boundary up over directly preceding comments/decorators, cuts the file there, then greedily packs consecutive blocks up to `max-chunk-chars` (1,500). Oversized blocks split at blank lines, then by line count. Each chunk gets a `// File: path (lines a-b)` header and `startLine`/`endLine` metadata.
3. **Why a generated `repo_id` column?** Filtering on `metadata` JSON with a jsonpath predicate lets HNSW return too few rows after filtering. In the synthetic test the original query returned 1.2 of 8 rows (recall 0.141). `V5__retrieval_columns.sql` adds `repo_id` as a stored generated column with a btree index; `ChunkSearchRepository` filters on it.
4. **How do you make code identifiers searchable by full text?** `search_tsv` (`V6`) concatenates three `tsvector`s with the `simple` config: raw text, camelCase split (`ClientIP` → `Client IP`), and path/punctuation split (`lib/router/layer.js` → `lib router layer js`). `KeywordQuery` applies the same splitting to the question and ORs the terms so ranking decides.
5. **How does the cache stay correct?** Result keys include the repo, a settings namespace (`h1-c40-k8`: hybrid flag, candidates, top-K) and the question; embedding keys include the embedding model. `IndexingService` calls `evictRepo` before and after re-indexing. TTLs: 7 d embeddings, 1 h results. Redis errors are treated as misses and a circuit breaker skips Redis during a cooldown, so chat keeps working if Redis is down.
6. **What happens if someone changes the embedding model?** `VectorStoreDimensionGuard` compares `vector_store.embedding`'s dimension with `app.embedding.dimensions` at startup and refuses to start with explicit instructions (drop table, reset repos, re-index) without altering data. `repositories.embedding_model` (V3) records which model indexed a repo, and `ChatService` rejects chat for a repo indexed with a different model.
7. **How does login work and where is the GitHub token stored?** Spring Security OAuth2 login with `GithubOAuth2UserService` → `UserService.upsertFromGitHub`, which encrypts the access token with `TextEncryptor` (`Encryptors.text`, password + hex salt from env) before saving. The session is a server-side servlet session; the `devpilot_auth` cookie in the browser is only a UX hint for redirects.
8. **How is streaming done?** `ChatController` returns an `SseEmitter` (180 s timeout). `ChatStreamHandler` calls the Spring AI `ChatClient` stream and forwards each token as a `token` event; on completion it saves the assistant message with its citations and sends `assistant_message` then `done`. The client reads the POST response with `fetch` and a manual SSE parser.
9. **How did you evaluate retrieval, and what are the limits?** 40 questions with file-level ground truth over 4 small public repos, Hit@1/Hit@5/MRR, harness calling `CodeContextRetriever` directly. Limits: small set (one question ≈ 0.025 Hit@k), file-level not line-level, no LLM-judged answer quality, and quality differed by one question between identical runs.
10. **Hit@5 dropped after chunking, and Express still has misses. Why, and what next?** Chunks are larger and file-header lines make test files that repeat the same words rank well; the three always-missed questions retrieve test files over the implementing file. Next steps I would try: demote test paths, a reranking stage, overlap between chunks, and `nomic-embed-text`'s `search_query:`/`search_document:` prefixes, each re-measured on the same questions. None of these has been tried.

## 9. Do not claim

- That the whole flow (login → sync → index → chat) was verified end to end through the HTTP API and browser. It was not: no GitHub OAuth app was available. Indexing used local checkouts of the pinned repos, so the GitHub Contents API path was not exercised by the benchmarks.
- Any latency as production latency. Everything is local Ollama on one laptop; Run B was measured under heavy machine load.
- TTFT as an improvement: it got worse (≈7 s → ≈11.5 s p50) because prompts grew ~60%. Run A TTFT figures are an artefact of Ollama prompt-prefix reuse.
- "Hit@5 improved". It went down (0.925 → 0.900). Hit@1 and MRR improved; those are small-sample results (40 questions, ±1 question between runs).
- The 100% cache hit rate as a real-world hit rate; it is a repeated-query test.
- The 92.5k-row filter result as production data; it is synthetic.
- That repeat-versus-cold latency has a known cause (§5).
- OpenAI results: the OpenAI provider path still exists but was not run or benchmarked here (no paid API was used).
- Any scale beyond 4 small/medium repos (481 files, 1,874 chunks).

## 10. Not run

Frontend flows in a browser, the real GitHub-API ingestion path, the chat endpoint over HTTP/SSE with a logged-in session, load/concurrency testing, any OpenAI provider run.
