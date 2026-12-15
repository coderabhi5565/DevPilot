Based on Aestheticsuraj234/devPilot, extended by Abhinav Gupta

# DevPilot

Chat with your GitHub repositories. DevPilot indexes a repo's source into Postgres + pgvector and answers questions about it with a streaming LLM, citing the files and line ranges it used.

## What this fork adds

The original project provided GitHub login, repo sync, fixed-window chunking, vector-only retrieval and SSE chat. This fork keeps all of that and adds:

- **Declaration-aware chunking.** Chunks are cut at function/class/method/heading boundaries and carry `startLine`/`endLine` and a `// File: path (lines a-b)` header, so citations now have line ranges.
- **Hybrid retrieval.** A repo-scoped vector search and a Postgres full-text search (`tsvector` + GIN, camelCase and path splitting) are merged with reciprocal rank fusion.
- **Multi-tenant-safe vector search.** A generated, indexed `repo_id` column replaces a jsonpath filter that ran after the HNSW scan and could return too few rows.
- **Redis cache** for query embeddings and retrieval results, evicted per repo on re-index, with a circuit breaker so chat still works when Redis is down.
- **Local models.** Run chat and embeddings on Ollama with no API key (OpenAI remains the default provider).
- **Bug fixes.** Shared `RestClient.Builder` mutated per call (cross-user token risk), missing `application.properties`, non-executable Maven wrapper, whole-table delete on re-index, symlink escape in the local file source.
- **Benchmarks and tests.** A one-command benchmark harness and 53 passing tests.

See [docs/PROJECT_OVERVIEW.md](docs/PROJECT_OVERVIEW.md) for how the code works, and [docs/REPORT.md](docs/REPORT.md) for exactly what was changed and measured.

## Architecture

```
 Browser (Next.js 16, React 19)
    |  REST + SSE (session cookie)
    v
 Spring Boot 4.1 API ---------------------------> GitHub REST API (repo list, tree, file contents)
    |  controllers -> services
    |
    |-- Indexing (async, 2-4 threads)
    |     RepoContentSource -> CodeFileFilter -> CodeChunker -> EmbeddingModel -> vector_store
    |
    |-- Chat
    |     question -> [Redis: results? embedding?] -> embed
    |          -> vector search (HNSW, repo_id) --+
    |          -> full-text search (GIN)  --------+-> reciprocal rank fusion -> top 8 chunks
    |          -> prompt -> ChatModel (stream) -> SSE tokens + citations
    v
 Postgres 16 + pgvector 0.8        Redis 7 (cache, optional)        Ollama or OpenAI
 users, repositories, chat_*,
 vector_store(embedding HNSW, repo_id btree, search_tsv GIN)
```

## Setup

Requirements: Java 21, Node 20+, Docker, and either an OpenAI API key or [Ollama](https://ollama.com).

```bash
cp .env.example .env     # then fill it in (see below)
docker compose up -d     # Postgres+pgvector on 127.0.0.1:5433, Redis on 127.0.0.1:6379

# Local models (optional, no API key):
ollama pull qwen3:4b && ollama pull nomic-embed-text

cd backend && ./mvnw spring-boot:run          # http://localhost:8080
cd client  && npm install && npm run dev      # http://localhost:3000
```

`.env` needs:

- `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET` from a GitHub OAuth app whose callback URL is `http://localhost:8080/login/oauth2/code/github`.
- `TOKEN_ENCRYPTOR_PASSWORD` (`openssl rand -hex 32`) and `TOKEN_ENCRYPTOR_SALT` (`openssl rand -hex 8`, must be hex).
- Either `OPENAI_API_KEY` with `AI_*_PROVIDER=openai` (default `EMBEDDING_DIMENSIONS=1536`), or `AI_CHAT_PROVIDER=ollama` and `AI_EMBEDDING_PROVIDER=ollama` with `EMBEDDING_DIMENSIONS=768`.

`.env` is gitignored; never commit it. The embedding dimension is fixed when the `vector_store` table is created, so switching embedding models needs a fresh table.

Run the tests (the benchmark is excluded from the normal run; the Redis tests use `REDIS_TEST_PORT`, default 6380, and skip if Redis is unreachable):

```bash
cd backend && ./mvnw test
```

Providers default to `openai` when the `AI_*_PROVIDER` variables are unset; `.env.example` sets them to `ollama`.

Run the benchmark. It indexes 4 pinned open-source repos from local clones, scores 40 questions and times retrieval and time-to-first-token. It builds the backend from a clean git worktree of the commit you name:

```bash
./benchmarks/run.sh <label> [git-ref]        # writes benchmarks/results/<label>.{json,md,log}
python3 benchmarks/compare.py benchmarks/results/baseline.json benchmarks/results/final.json
```

## Benchmark results

4 pinned repos (itsdangerous, gin, express, flask): 481 files. 40 questions with ground-truth files, file-level scoring, top-8 chunks. Local Ollama models (`nomic-embed-text`, `qwen3:4b`) on one Apple Silicon laptop. "Baseline" is the original pipeline at commit `fc28440`; "final" is `af2392f`. Raw data: [benchmarks/results/](benchmarks/results/).

| Metric | Baseline | Final | Note |
|---|---|---|---|
| Chunks indexed | 2985 | 1874 | declaration-aware chunks are larger |
| Hit@1 | 0.450 | 0.550 | same result on both repeat runs (across all the changes, not hybrid alone) |
| Hit@5 | 0.925 | 0.900 | one question fewer; this got slightly worse |
| MRR | 0.639 | 0.695 | repeat run: 0.692 |
| Citations with line ranges | 0% | 100% | 0 of 183 vs all |
| Retrieval p50, repeated question | 30.8 ms | 0.7 ms | Redis hit (repeat run 0.8 ms); first-ask retrieval is unchanged (33.1 vs 35.9 ms) |
| Time to first token p50 | 1.1 s / 4.7 s | 6.6 s / 7.2 s | worse, and noisy; see below |

Multi-tenant filtered search (synthetic, 92,535 rows): the original filtered query returned 1.2 of 8 rows on average (recall@8 0.141); the repo-scoped query returned 8 of 8 (recall@8 1.000). See `benchmarks/results/scale_filter.md`.

Caveats, in short: TTFT got worse because prompts are about 56% larger on average (mean 10,591 vs 6,798 chars; median +61%; measured on the baseline repeat run and the final run) and a concurrent benchmark from another process was using the same Ollama server, so TTFT varied 1.1 s to 4.7 s between two identical baseline runs. Hit@5 dropped slightly. The question set is small (40). The GitHub API indexing path and OAuth login were not exercised end to end. Full list in [docs/REPORT.md](docs/REPORT.md#5-what-failed-and-what-you-should-not-claim).
