> Based on [DevPilot by Aestheticsuraj234](https://github.com/Aestheticsuraj234/devPilot). The original application (GitHub login, repo sync, chat UI) is theirs. The retrieval work, local-model support, schema migrations, caching and benchmarks in this repository are additions, listed in [docs/REPORT.md](docs/REPORT.md).

# DevPilot

Chat with a GitHub repository. Sign in with GitHub, pick a repo, DevPilot indexes its source into Postgres (pgvector), and answers questions with streamed responses and citations that link to file and line ranges.

Everything runs locally and free by default: Postgres + Redis in Docker, and [Ollama](https://ollama.com) for embeddings and chat. OpenAI is optional (`AI_*_PROVIDER=openai`) and not needed.

## Architecture

```
Browser ── Next.js 16 (client/, :3000)
   │  REST + SSE, session cookie (CORS, credentials)
   ▼
Spring Boot 4.1 monolith (backend/, :8080)
   ├─ controllers   Auth · Repo · Chat (SSE)
   ├─ indexing      GitHub tree/contents → CodeFileFilter → CodeChunker (declaration-aware, line ranges)
   │                → EmbeddingModel → pgvector      (async, 2–4 worker threads)
   ├─ retrieval     query embedding ──► vector search (HNSW, cosine) ─┐
   │                question keywords ► full-text search (GIN) ───────┴─► reciprocal rank fusion → top 8
   │                Redis cache: query embeddings (7 d) + results (1 h), evicted per repo on re-index, fails open
   └─ chat          prompt = system rules + retrieved chunks + question → Ollama chat model → SSE tokens
        │                │                         │
   PostgreSQL 16 + pgvector            Redis 7             Ollama (host) · api.github.com
   (Flyway-managed schema)
```

Not microservices: one backend process, one database, one cache. No gateway or message broker. A full walkthrough with request flows and file references is in [docs/PROJECT_OVERVIEW.md](docs/PROJECT_OVERVIEW.md).

## Setup

Prerequisites: JDK 21, Node 22, Docker, Ollama.

```bash
ollama pull nomic-embed-text          # embeddings, 768-d
ollama pull qwen2.5-coder:7b          # chat

cp .env.example .env                  # then fill in the two GitHub values below
docker compose up -d                  # Postgres+pgvector on :5433, Redis on :6379
cd backend && ./mvnw spring-boot:run  # http://localhost:8080
cd client  && npm ci && npm run dev   # http://localhost:3000
```

**You must fill in (in `.env`):**

| Value | Where it comes from |
|---|---|
| `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET` | GitHub → Settings → Developer settings → OAuth Apps → New. Homepage `http://localhost:3000`, callback `http://localhost:8080/login/oauth2/code/github` |
| `TOKEN_ENCRYPTOR_PASSWORD`, `TOKEN_ENCRYPTOR_SALT` | any secret; the salt must be hex (`openssl rand -hex 8`) |

Everything else defaults to local Docker and Ollama. The schema (including the pgvector table) is created by Flyway migrations in `backend/src/main/resources/db/migration`. If you change the embedding model to one with a different dimension, the backend refuses to start with instructions rather than altering your data.

**Status:** the login → sync → index → chat flow through the real HTTP endpoints and browser was **not** exercised in this work (it needs your GitHub OAuth app). Indexing, retrieval, caching and time-to-first-token were measured through the real backend beans by the benchmark harness below.

## Benchmark results

40 questions with ground-truth files over 4 pinned open-source repos (pallets/flask 3.1.0, pallets/itsdangerous 2.2.0, gin-gonic/gin v1.10.0, expressjs/express 4.21.2; 481 files). Embeddings: Ollama `nomic-embed-text` (768-d). Retrieval returns the top 8 chunks. Measured on one Apple Silicon laptop (10 CPUs) with local Ollama, so **absolute latencies are machine-specific**.

| Metric | Baseline (original) | Final (chunking + hybrid + cache) |
|---|---|---|
| Hit@1 | 0.450 | 0.550 – 0.575 |
| Hit@5 | 0.925 | 0.900 |
| MRR | 0.639 | 0.695 – 0.707 |
| Citations with line ranges | 0% (0 / 183) | 100% (320 / 320) |
| Chunks indexed (481 files) | 2,985 | 1,874 |
| Retrieval p50, first ask | 27.6 ms | 24.2 ms |
| Retrieval p50, repeated ask | 39.4 ms (no cache) | 0.5 ms (cache hit) |

Final ranges are two full runs; baseline quality was identical in both. The repeated-ask row measures the same 40 questions asked again, so a 100% hit rate there is by construction. Time-to-first-token with `qwen2.5-coder:7b` got **worse** (≈7 s → ≈11.5 s p50) because prompts grew about 60%. How every number was measured, what did not improve, and what not to claim: [docs/REPORT.md](docs/REPORT.md). Raw data: [benchmarks/results/](benchmarks/results).

Reproduce: `./benchmarks/run.sh <label> [git-ref]` (builds the ref from a clean worktree, re-indexes, evaluates).

## Tests

`cd backend && mvn test` runs 53 tests (chunker, keyword query, rank fusion, Redis cache incl. eviction and fail-open, GitHub client, context load). The benchmark is excluded from the normal run.
