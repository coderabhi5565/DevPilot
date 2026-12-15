# DevPilot — Project Overview

Written from a read-only pass over the repo at commit `2ffc565` (local branch `main`; `origin/master` also exists). Every claim cites a file. Where the code does not settle something, it says so.

Conventions: `B/` = `backend/src/main/java/devPilot/backend/`, `C/` = `client/`.

## 1. What it does and who it's for

DevPilot is a "chat with your GitHub repo" tool. A developer signs in with GitHub, picks one of their repositories (public or private), and DevPilot downloads the source files, splits them into chunks, embeds the chunks with OpenAI, and stores the vectors in Postgres (pgvector). After indexing, the user opens a chat and asks questions about the code. The backend retrieves the most similar chunks, sends them plus the question to an OpenAI chat model, and streams the answer back token by token, with "citation" chips linking to the files on GitHub.

Intended users: individual developers who want to onboard to, or query, a codebase. The app is single-tenant per user. Every repo, session and message is scoped to the signed-in user's id (`RepoService.requireOwned`, `ChatService.requireSession`). There are no teams, orgs, billing or admin features.

## 2. Architecture

**It is a two-process app plus one database — not microservices.** There is no API gateway, no message broker, no event bus and no service-to-service REST. Everything the task description calls "services" is a package inside one Spring Boot monolith.

```
 Browser ── Next.js 16 app (C/, :3000 by default)
   │          pages: /login /auth/callback /dashboard /chat/[repoId]
   │          proxy.ts: redirects on a client-set cookie (UX only)
   │
   │  fetch(..., credentials:"include")   direct cross-origin calls, no gateway
   │  NEXT_PUBLIC_API_BASE_URL, default http://localhost:8080   (C/lib/api.ts)
   ▼
 Spring Boot 4.1.0 monolith (backend/, :8080 assumed — port not in repo)
   ├─ controllers/   AuthController  RepoController  ChatController
   ├─ security/      GithubOAuth2UserService, AppUserPrincipal, CurrentUser
   ├─ services/      UserService  RepoService  ChatService
   ├─ services/github/    GithubApiClient (RestClient)  GitHubRateLimiter (Thread.sleep)
   ├─ services/indexing/  IndexingService (@Async)  CodeChunker  CodeFileFilter
   └─ services/ai/        CodeContextRetriever  ChatPromptBuilder  ChatStreamHandler  CitationMapper
        │                     │                    │
        │ JPA/Hibernate       │ Spring AI VectorStore   │ Spring AI ChatModel / EmbeddingModel
        ▼                     ▼                    ▼
   PostgreSQL 16 + pgvector (docker-compose, host port 5433)      api.github.com   OpenAI API
```

Communication styles actually present:
- **REST/JSON** browser → backend (`B/controllers/*`).
- **SSE** backend → browser for chat tokens (`B/controllers/ChatController.java`, `B/services/ai/ChatStreamHandler.java`).
- **Polling** for indexing progress: the client refetches every 1.5–2 s while status is `INDEXING` (`C/hooks/use-repos.ts`).
- **In-process async**: `@Async("indexingExecutor")` thread pool, core 2 / max 4 / queue 50 (`B/config/AppConfig.java`).
- **Outbound HTTPS** to GitHub REST (`B/services/github/GithubApiClient.java`) and to OpenAI (through Spring AI).

Not present: gateway routing, Kafka/RabbitMQ or any events, WebSockets, Redis, a job queue.

## 3. Tech stack (exact versions)

Backend — `backend/pom.xml`
- Spring Boot parent `4.1.0`; Java `21` (`java.version`); Spring AI BOM `2.0.0`
- Starters: actuator, data-jpa, security, security-oauth2-client, webmvc (servlet/Tomcat — `tomcat-embed-core-11.0.22` in the built jar), `spring-ai-starter-model-openai`, `spring-ai-starter-vector-store-pgvector`
- `org.postgresql:postgresql` (runtime), Lombok, explicit `jakarta.validation:jakarta.validation-api:3.1.1`
- Resolved in the built jar: Hibernate Core `7.4.1.Final`, Spring Security `7.1.0`, Jackson 3.1.4 (`tools.jackson`, used by `CitationMapper`) plus Jackson 2.21.4
- Maven wrapper pins Maven `3.9.16` (`backend/.mvn/wrapper/maven-wrapper.properties`)

Frontend — `client/package.json`
- Next `16.2.12` (Turbopack), React / ReactDOM `19.2.4`, TypeScript `^5`, Tailwind `^4`
- `@tanstack/react-query ^5.101.4`, `streamdown ^2.5.0` + `@streamdown/code ^1.1.1` (markdown), `@base-ui/react ^1.6.0`, `shadcn ^4.15.0`, `recharts ^3.8.0`, `next-themes`, `lucide-react`, `react-icons`
- Only `dev`, `build`, `start`, `lint` scripts. There is no test runner.

Infra — `docker-compose.yml`
- One service: `pgvector/pgvector:pg16`, container `devpilot-postgres`, db `devpilot`, user/password `postgres`/`postgres`, host port `5433` → 5432, named volume `devpilot_pg_data`, healthcheck via `pg_isready`.
- `docker/postgres/init-extensions.sql` creates extensions `vector`, `hstore`, `uuid-ossp`.
- No Dockerfile for the backend or the client. Neither app is containerised.

Models: **the repo does not say which OpenAI chat or embedding model is used.** `application.properties` is gitignored (see §7), and no Java code sets a model. Spring AI's starter default applies, and I did not confirm its name.

## 4. Request flows (traced through code)

### 4.1 GitHub OAuth login
1. `C/app/login/page.tsx` sends the browser to `getGithubLoginUrl()` = `${API_BASE}/oauth2/authorization/github` (`C/lib/api.ts`). That endpoint is Spring Security's standard OAuth2 login.
2. `B/config/SecurityConfig.java` configures `oauth2Login` with `GithubOAuth2UserService` as the user-info service. Public paths: `/api/auth/login-url`, `/oauth2/**`, `/login/oauth2/**`, `/error`. `/api/**` otherwise requires authentication, and unauthenticated calls get a bare 401 (`HttpStatusEntryPoint`).
3. `GithubOAuth2UserService.loadUser` delegates to `DefaultOAuth2UserService` (calls GitHub `/user`), reads the access token and scopes, then calls `UserService.upsertFromGitHub`.
4. `UserService.upsertFromGitHub` finds the user by `github_id` or creates one. It stores login, name (falling back to login), avatar, scopes, and the access token encrypted with `TextEncryptor` (`B/config/CryptoConfig.java`, `Encryptors.text(password, salt)`).
5. The returned `AppUserPrincipal` (id = DB UUID) goes into the HTTP session. `SessionCreationPolicy.IF_REQUIRED`, so this is a normal servlet session (JSESSIONID-style cookie). The success handler redirects to `${app.frontend-url}/auth/callback`; the failure handler to `/login?error=oauth_failed`.
6. `C/app/auth/callback/page.tsx` calls `GET /api/auth/me` (`AuthController.me`). On success `useCurrentUser` (`C/hooks/use-auth.ts`) sets a JS-readable cookie `devpilot_auth=1` and redirects to `/dashboard`.
7. `C/proxy.ts` (Next 16 "proxy", the middleware replacement) uses that cookie only to redirect `/dashboard` and `/chat` visitors to `/login`. It is a UX gate. Real authorisation is the server session. `RequireAuth` (`C/components/providers/require-auth.tsx`) re-checks via `/me`.
8. Logout: `POST /api/auth/logout` (Spring Security `logout()`), returns 204, invalidates the session and deletes a cookie named `DEVPILOT_SESSION`. Nothing in the code sets that cookie name. It only works if `application.properties` renames the session cookie. Unverified.

### 4.2 Repository sync and ingestion
Sync (`GET /api/repos?refresh=true|false`, `RepoController.list`):
- `RepoService.syncAndListRepos` decrypts the user's token and calls `GithubApiClient.listUserRepos`: `GET /user/repos?affiliation=owner,collaborator,organization_member&sort=updated&per_page=100`, up to **10 pages (1000 repos)**.
- Each repo is upserted by `(user_id, github_repo_id)`. Repos deleted on GitHub are never removed locally.
- The client first calls `?refresh=false` and only syncs if the list is empty (`useRepos` in `C/hooks/use-repos.ts`). A "Refresh" button forces `refresh=true`.

Ingestion (`POST /api/repos/{id}/index` → 202):
1. `IndexingService.startIndexing`: ownership check, rejects if already `INDEXING` (400), resets counters, sets `INDEXING`.
2. `indexAsync` (`@Async("indexingExecutor")`) runs `doIndex`:
   - decrypt token; **delete all existing vectors for the repo** (`vectorStore.delete` with filter `repoId == <uuid>`, failures only logged);
   - `GithubApiClient.getRepoTree` = `GET /repos/{o}/{r}/git/trees/{defaultBranch}?recursive=1`;
   - filter blobs through `CodeFileFilter.isEligible`: skips `node_modules .git dist build target .next vendor __pycache__ .idea .vscode coverage out`, lockfiles, dotfiles, files over `app.indexing.max-file-bytes` (default 102400), and anything not in a whitelist of ~50 extensions (plus Dockerfile/Makefile);
   - **per file**, one `GET /repos/{o}/{r}/contents/{path}` call (base64-decoded), then `CodeChunker.chunkFile`, then buffer; flush with `vectorStore.add(batch)` every 32 chunks;
   - `GitHubRateLimiter.pause()` = `Thread.sleep(app.github.api-delay-ms, default 50)` after each file;
   - progress is written to `repositories` every 5 files (`files_total`, `files_processed`, `chunk_count`); `markReady` sets `READY` and `indexed_at`; any exception sets `FAILED` with the message (cut to 2000 chars).
3. A per-file exception is logged and the file skipped; the run still ends `READY` (no count of skipped files is stored).

### 4.3 Chunking and embedding
- **Chunker:** `B/services/indexing/CodeChunker.java`. Spring AI `TokenTextSplitter` with `chunkSize = max(50, app.indexing.chunk-size / 4)`. Default `app.indexing.chunk-size` = 800, so **200 tokens per chunk**. Other splitter settings are library defaults (the Spring AI class shows `MIN_CHUNK_SIZE_CHARS = 350`, `MAX_NUM_CHUNKS = 10000`). **No overlap** is configured, and the splitter is generic text-oriented, not language/AST-aware.
- Each file is turned into one `Document` whose text is `"// File: <path>\n" + content`, with metadata `repoId`, `filePath`, `language` (= file extension). After splitting, each chunk gets `chunkIndex`.
- **Embedding model:** not stated in the repo (see §3). Vectors are produced inside `VectorStore.add()` by Spring AI's `EmbeddingModel` (OpenAI starter), in batches of 32 documents.
- **Vector store:** Spring AI `PgVectorStore`. Library defaults from the 2.0.0 jars: table `public.vector_store`, id type UUID, index type **HNSW**, distance **cosine**, dimensions auto (`-1` in `PgVectorStoreProperties`). The repo overrides none of these in code, and `application.properties` is absent, so the actual values are unconfirmed. Whether the table is created depends on `spring.ai.vectorstore.pgvector.initialize-schema`. Spring AI's default is off, and the repo's init SQL only creates the extension. The table schema is therefore unverified.
- Spring AI's pgvector store keeps document text in a `content` column and metadata as `jsonb`. This is library behaviour and I did not run it.

### 4.4 Question answering (RAG)
`ChatService.streamReply` (`B/services/ChatService.java`):
1. `requireSession` (session must belong to the user) and `requireOwned` (repo); repo must be `READY`.
2. Persist the USER message.
3. `CodeContextRetriever.retrieve`: `vectorStore.similaritySearch` with query = the raw question, `topK = 8` (`RagSettings.TOP_K_CHUNKS`), filter `repoId == <uuid>`. No similarity threshold, no reranking, no query rewriting, no hybrid/keyword search.
4. Context = the chunk texts joined by `\n\n---\n\n`, or `(no matching code chunks found)`. Citations = `CitationMapper.fromDocument` per chunk (`filePath, startLine, endLine, language`), then `.distinct()`.
5. `ChatPromptBuilder`: system prompt "You are DevPilot… Answer using ONLY the provided code context. If the context is insufficient, say you are unsure. Cite file paths and line ranges when relevant. Be concise and technical." The user prompt is `Code context:\n<chunks>\n\nUser question:\n<q>`.
6. `ChatStreamHandler.stream` builds `ChatClient.builder(chatModel).build().prompt().system(..).user(..).stream().content()`. **Only these two messages are sent. Earlier messages in the session are not included**, so each question is answered with no conversation memory.
7. Citations are **not** parsed from the model's output. They are simply the retrieved chunks' metadata, attached to the saved assistant message as JSON (`chat_messages.citations`).

### 4.5 Streaming and chat sessions
- Endpoints (`B/controllers/ChatController.java`): `POST /api/chat/sessions` (requires repo `READY`; default title `Chat with <fullName>`), `GET /api/chat/sessions?repositoryId=`, `GET /api/chat/sessions/{id}` (returns the messages), `POST /api/chat/sessions/{id}/messages` (produces `text/event-stream`).
- SSE is a Spring MVC `SseEmitter` with a 180 s timeout (`RagSettings.STREAM_TIMEOUT_MS`). Events, in order: `user_message` (saved message), many `token` (each a JSON string), `assistant_message` (saved message + citations), `done` (`[DONE]`). The assistant message is persisted only on stream completion (`ChatStreamHandler.completeStream`).
- Client (`C/lib/stream-chat.ts`) uses `fetch` + `ReadableStream` and parses SSE by hand (needed because it is a POST). `useStreamChat` (`C/hooks/use-chat.ts`) adds an optimistic user message, appends tokens to `streamText`, and swaps in the saved messages. "Stop" aborts the fetch.
- Session management: sessions are listed per `(user, repo)` newest first. `ChatView` auto-creates one if none exists, and the sidebar has a "New chat" button. There is no rename, delete, or pagination, and the title is never derived from the first message.
- Session state lives only in Postgres. There is no cache layer.

## 5. Database schema

There are **no migrations** (no Flyway/Liquibase, no `schema.sql` in the repo). Tables are presumably created by Hibernate `ddl-auto` set in the missing `application.properties`. This is unverified. Below is what the JPA entities declare (`B/entity/*`).

| Table | Key columns | Constraints / indexes declared |
|---|---|---|
| `users` | `id` UUID PK, `github_id` BIGINT, `github_username`, `display_name`, `avatar_url`, `access_token` TEXT (encrypted), `token_scopes`, `created_at` | `github_id` unique |
| `repositories` | `id` UUID PK, `user_id`, `github_repo_id`, `owner`, `name`, `full_name`, `is_private`, `default_branch`, `language`, `html_url`, `description`, `index_status` (PENDING/INDEXING/READY/FAILED, stored as string), `indexed_at`, `chunk_count`, `files_total`, `files_processed`, `error_message`, `created_at`, `updated_at` | unique `(user_id, github_repo_id)`. No FK to `users`. |
| `chat_sessions` | `id` UUID PK, `user_id`, `repository_id`, `title` (≤200), `created_at` | none besides PK. No FKs. |
| `chat_messages` | `id` UUID PK, `session_id`, `role` (USER/ASSISTANT), `content` TEXT, `citations` TEXT (JSON array), `created_at` | none besides PK. No FKs. No index on `session_id`. |
| `vector_store` | created by Spring AI, not by this repo's code | HNSW + cosine by library default. Unconfirmed (see §4.3). |

Notes: relationships are plain UUID columns, not JPA associations or foreign keys, so nothing cascades. Deleting a user or repo would orphan sessions, messages and vectors. Messages are queried by `session_id` and sessions by `(user_id, repository_id)` (`B/repository/*`) with no declared indexes.

## 6. Redis: where it is and is not used

**Redis is not used anywhere.** Evidence: no Redis/Lettuce/Jedis/Spring Session/Spring Cache/Bucket4j/Resilience4j dependency in `backend/pom.xml`; no `@Cacheable` or `@EnableCaching` in `B/`; no Redis service in `docker-compose.yml`. The only "redis" string in the repo is a language icon mapping in `C/components/icons/language-icon.tsx`.

Concretely, for each thing Redis is often used for:
- **Caching:** none. Repo lists and chunks are read from Postgres or GitHub every time. The only cache is the client-side TanStack Query cache.
- **Rate limiting:** none per user or API. `GitHubRateLimiter` (`B/services/github/GitHubRateLimiter.java`) is just a fixed `Thread.sleep(50ms)` between GitHub file fetches. There is no limit on chat or index requests and no handling of GitHub or OpenAI 429s.
- **Sessions:** plain in-memory servlet `HttpSession` (Spring Security `IF_REQUIRED`). Sessions are lost on restart and can't be shared across instances.
- **Queues:** indexing uses an in-JVM thread pool (`AppConfig.indexingExecutor`). Jobs are lost on restart.

## 7. Running locally, and whether it builds and runs

**What I verified (build only):**
- `cd backend && mvn -q -B -DskipTests package` → succeeded, produced `backend/target/backend-0.0.1-SNAPSHOT.jar` (system Maven 3.10.3 rather than the wrapper-pinned 3.9.16, JDK 21.0.13).
- `cd client && npm ci && npx tsc --noEmit && npm run build` → install and TypeScript check clean; `next build` succeeded (Next 16.2.12), producing routes `/`, `/auth/callback`, `/chat/[repoId]`, `/dashboard`, `/dashboard/overview`, `/dashboard/settings`, `/login`.
- `npm run lint` → **4 problems (2 errors, 2 warnings)**: `react-hooks/set-state-in-effect` errors in `C/components/ui/carousel.tsx:98` and `C/hooks/use-mobile.ts:14`; unused-var warnings in `C/hooks/use-auth.ts` (`ApiError`) and `C/components/providers/query-provider.tsx` (`setQuery`).
- I did not run the backend tests.

**What I could NOT verify (do not assume it runs):**
- I did not start the backend, because `backend/src/main/resources/application.properties` is **gitignored** (`.gitignore` line 1) and does not exist in the clone. The `resources/` directory is absent entirely. There is no `.env.example` or README for the backend, and `.vscode/launch.json` references a `${workspaceFolder}/.env` that isn't in the repo. Without it the app will fail at startup because `@Value("${app.cors.allowed-origins}")` and the other `@Value` keys below have no defaults.
- The Docker daemon wasn't running on this machine, so I did not start Postgres either.
- The single test, `BackendApplicationTests.contextLoads` (`backend/src/test/.../BackendApplicationTests.java`), needs a database and those properties, so it will fail on a fresh clone. It is the only test in the repo (backend or client).

**Properties the code reads (reconstructed from `@Value` and the dependencies; exact names for datasource/OAuth/OpenAI are standard Spring and not shown in the repo):**

| Key | Source | Default |
|---|---|---|
| `app.cors.allowed-origins` (comma-separated) | `B/config/CorsConfig.java` | none, required |
| `app.frontend-url` | `B/config/SecurityConfig.java` | none, required |
| `app.token-encryptor-password`, `app.token-encryptor-salt` | `B/config/CryptoConfig.java` | none, required. Spring's `Encryptors.text` expects the salt to be hex. |
| `app.github.api-delay-ms` | `GitHubRateLimiter` | 50 |
| `app.indexing.chunk-size` | `CodeChunker` | 800 |
| `app.indexing.max-file-bytes` | `IndexingService` | 102400 |
| `spring.datasource.url/username/password` | standard | none. Compose DB is `jdbc:postgresql://localhost:5433/devpilot`, `postgres`/`postgres`. |
| `spring.security.oauth2.client.registration.github.client-id/secret` (+ scope incl. `repo` for private repos) | standard | none |
| `spring.ai.openai.api-key` | standard | none |
| `spring.jpa.hibernate.ddl-auto`, `spring.ai.vectorstore.pgvector.initialize-schema` | standard | not known. Must be set so tables get created. |

**Probable steps once those exist:**
```bash
docker compose up -d                     # Postgres+pgvector on localhost:5433
cd backend && ./mvnw spring-boot:run     # needs application.properties (or env vars)
cd client && npm ci && npm run dev       # http://localhost:3000
# optional: NEXT_PUBLIC_API_BASE_URL (default http://localhost:8080)
```
A GitHub OAuth App is needed with callback `http://localhost:8080/login/oauth2/code/github`. This is Spring's default redirect path, and I inferred it rather than reading it from config.

## 8. Honest assessment

**Well built**
- Clear layering and naming. The RAG pipeline is split into retrieve / build-prompt / stream / map-citations (`B/services/ai/*`), and `ChatService.streamReply` documents the flow.
- Per-user ownership checks on every repo and session access. Vector retrieval is filtered by `repoId` after ownership is checked.
- GitHub tokens are encrypted at rest (`UserService`). The token is never sent to the client (`UserResponse` has no token).
- Sensible indexing guardrails: file-type and size filters, lockfile and vendor-dir skipping, batched vector writes, progress reporting, a FAILED state with an error message, and retry in the UI.
- The frontend is polished: TanStack Query with polling, optimistic messages, a hand-rolled SSE reader that supports abort, and an error/empty state for each stage. `tsc` and `next build` pass.

**Missing**
- No config template, README, or migrations, so a fresh clone can't be run without guesswork. Nothing containerises the apps. Only one test exists.
- No chat memory (§4.4.6), no similarity threshold or reranking, no re-index on push or incremental update, no repo/session delete, no per-user quotas or rate limits, no cost controls on OpenAI usage.
- No observability beyond actuator (and I didn't check which endpoints are exposed).

**Bugs and weak spots (from reading the code; not runtime-tested)**
1. **Citations never have line numbers.** `CitationMapper.fromDocument` reads `startLine`/`endLine`, but `CodeChunker` never writes them, so they are always `null`. The prompt still tells the model to "cite … line ranges", and the UI's `#L…` anchor logic (`C/components/chat/citation-chips.tsx`) is dead code in practice. Because `CitationDto` equality includes the line fields, `.distinct()` collapses all chunks of the same file into one chip.
2. **The model often can't see file paths.** The `// File: <path>` header is prepended once, before splitting, so only the first chunk of a file contains it. `CodeContextRetriever` sends `Document::getText` only and never the `filePath` metadata, so for chunks 2..n the LLM has no filename to cite.
3. **Citations are "what was retrieved", not "what was used".** All up-to-8 retrieved files are shown even if the answer ignores them.
4. **Stuck `INDEXING` state.** The status is set in the DB before the async job runs. If the JVM restarts or the queue is full (capacity 50, then the executor rejects), the repo stays `INDEXING` forever and `startIndexing` refuses to restart it ("already being indexed"). There is no stale-job recovery. The check-then-set in `startIndexing` is also not atomic, so two quick clicks can race.
5. **`@Transactional` on `updateProgress` / `markReady` / `markFailed` is ineffective.** They are `protected` and called from within the same class (self-invocation bypasses the proxy). Each `repositoryRepository.save` still commits on its own, so it works, but the annotation is misleading. `IndexingService` also uses `jakarta.transaction.Transactional` while the other services use Spring's.
6. **Re-index wipes vectors first.** `deleteExistingVectors` runs before the new data is fetched, and a failure leaves the repo with partial or no vectors and status `FAILED`.
7. **GitHub ingestion is slow and fragile.** One Contents API call per file plus a fixed 50 ms sleep, so large repos take minutes and consume the user's 5,000 req/h quota. The tree response's `truncated` flag (large repos) is ignored, and there is no retry or backoff on 403/429. Contents API entries over 1 MB return no inline content (guarded only by the 100 KB filter). A skipped file is only logged, so `READY` can hide missing files.
8. **Retrieval quality limits.** The generic 200-token, no-overlap splitter cuts code at arbitrary points. Pure vector search over raw questions will miss symbol-name queries. Filtering is on a `jsonb` metadata field, so HNSW with a post-filter can return fewer than 8 results for repos that are a small share of the table. I did not measure this.
9. **Validation is probably not enforced.** `ChatMessageRequest` uses `@NotBlank` and controllers use `@Valid`, but `pom.xml` only adds `jakarta.validation-api` (no `spring-boot-starter-validation`/Hibernate Validator; no validator jar in the built fat jar). Blank messages probably pass through. Not runtime-tested.
10. **Security posture.**
    - CSRF is disabled (`SecurityConfig`) while auth is a session cookie and CORS allows credentials from the configured origin(s). The cookie's SameSite setting isn't visible in the repo.
    - `GlobalExceptionHandler.handleGeneric` returns `ex.getMessage()` in 500 responses, which can leak internals.
    - `UserService.requiredById` throws `IllegalArgumentException`, which becomes a 500.
    - `devpilot_auth` is a plain client-set cookie. It is harmless on its own but easy to forge, and it can outlive the server session (7 days vs the server's session timeout).
11. **Streaming edge cases.** If the model call errors mid-stream, the user message is already saved but no assistant message is, and the client sees a truncated stream. The client doesn't handle a server `error` event. `onDone` can fire twice (`C/lib/stream-chat.ts`). A client disconnect doesn't cancel the OpenAI call. Writes to the `SseEmitter` happen from Reactor threads.
12. **Data model.** No foreign keys, no cascades and no declared indexes on `chat_messages.session_id` or `chat_sessions(user_id, repository_id)`. Orphans are possible. Sessions are never deleted.
13. **Repo sync** never prunes repos removed on GitHub and silently caps at 1000 repos. `?refresh=true` is the server default, so any caller that omits the param hits GitHub every time.
14. **Housekeeping.** `pom.xml` has empty `<name/>`, `<url/>`, `<license/>` and similar elements. `RagSettings` Javadoc points to a non-existent package (`devPilot.backend.service.indexing`). A stray `;` follows `deleteExistingVectors`. Lint errors are listed in §7. There are 61 generated shadcn UI files in `C/components/ui`, many unused.

**Unclear / could not determine:** chat and embedding model names, vector dimensions, actual pgvector index and schema creation, server port, session cookie name and timeout, which actuator endpoints are exposed, and whether the app actually runs end to end. All of that sits in the missing `application.properties` or needs a live run with Docker, GitHub OAuth credentials and an OpenAI key.
