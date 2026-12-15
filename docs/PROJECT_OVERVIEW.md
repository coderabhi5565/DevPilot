# DevPilot: Project Overview

## 1. What it does

DevPilot lets a signed-in GitHub user ask questions about their own repositories. The backend syncs the user's repo list from GitHub, indexes selected repos by fetching their source files, chunking them, and storing embeddings in Postgres with pgvector. Chat questions run a vector similarity search over the chunks of one repo, send the top matches to an OpenAI chat model, and stream the answer back to the browser with file-path citations.

Paths in this document are relative to the repository root unless stated otherwise. Backend Java paths are under `backend/src/main/java/devPilot/backend/`, abbreviated `BE/` in the flow notes below.

## Status in this fork

This document describes the **original** code at commit `d55b3b5` unless a note says otherwise. This fork (branch `feat/rag-improvements`) has since changed these items; see `docs/REPORT.md` for the commits and measurements:

- Fixed: no `application.properties` (now env-driven, see `.env.example`), non-executable `mvnw`, the shared `RestClient.Builder` bug, missing line numbers in citations, header only in the first chunk, fixed-size windows (now declaration-aware chunks), pure vector search (now hybrid with full-text + RRF), the post-HNSW repo filter (now a generated, indexed `repo_id` column), the whole-table delete on re-index, and the ignored `truncated` flag (now logged as a warning).
- Added: Redis caching of query embeddings and retrieval results (section 6 below describes the original, which had none), Ollama as an alternative provider, and the benchmark harness in `benchmarks/`.
- Not changed: everything under the "Chat", "Security and errors" and the stuck-`INDEXING` items in section 8, and the Next.js client.

## 2. Architecture

```
+-----------------------------+
|  Browser                    |
|  Next.js 16 app (client/)   |
|  TanStack Query, SSE reader |
+--------------+--------------+
               |  HTTP (fetch, credentials: include)
               |  SSE for POST /api/chat/sessions/{id}/messages
               |  session cookie set by backend origin
               v
+-----------------------------------------------+
|  Spring Boot 4.1.0 API (backend/)             |
|                                               |
|  controllers/  AuthController, RepoController,|
|                ChatController                 |
|       |                                       |
|  services/     UserService, RepoService,      |
|                ChatService                    |
|       |                                       |
|  services/indexing/  IndexingService,         |
|                      CodeChunker, CodeFileFilter|
|  services/ai/        CodeContextRetriever,    |
|                      ChatPromptBuilder,       |
|                      ChatStreamHandler        |
|  services/github/    GithubApiClient          |
|  security/           GithubOAuth2UserService  |
+------+----------------+----------------+------+
       |                |                |
       | JPA / JDBC     | REST           | Spring AI
       v                v                v
+-------------------+ +----------------+ +-----------------------+
| Postgres 16       | | GitHub REST    | | OpenAI via Spring AI  |
| + pgvector        | | API            | | chat + embeddings     |
| (docker compose,  | | api.github.com | | (spring-ai-starter-   |
|  host port 5433)  | |                | |  model-openai)        |
+-------------------+ +----------------+ +-----------------------+
```

The frontend calls the backend directly at `NEXT_PUBLIC_API_BASE_URL` (default `http://localhost:8080`, see `client/lib/api.ts:getApiBaseUrl`). `client/next.config.ts` has no rewrites, so there is no Next.js proxy to the backend.

## 3. Tech stack and versions

Versions are copied from `backend/pom.xml` and `client/package.json`.

Backend (`backend/pom.xml`):

| Item | Version or source |
|---|---|
| Java | 21 (`java.version`) |
| Spring Boot | 4.1.0 (`spring-boot-starter-parent`) |
| Spring AI | 2.0.0 (`spring-ai.version`, imported via `spring-ai-bom`) |
| Spring AI starters | `spring-ai-starter-model-openai`, `spring-ai-starter-vector-store-pgvector` (versions from BOM). This fork adds `spring-ai-starter-model-ollama` for running locally without an API key. |
| Spring Boot starters | actuator, data-jpa, security, security-oauth2-client, webmvc |
| Postgres JDBC | `org.postgresql:postgresql` (runtime, version managed by Boot parent) |
| Validation | `jakarta.validation:jakarta.validation-api` 3.1.1 |
| Lombok | managed by Boot parent (annotation processor) |

Frontend (`client/package.json`, ranges as written):

| Item | Version |
|---|---|
| next | 16.2.12 |
| react / react-dom | 19.2.4 |
| @tanstack/react-query | ^5.101.4 |
| tailwindcss / @tailwindcss/postcss | ^4 |
| shadcn (CLI) / @shadcn/react | ^4.15.0 / ^0.2.1 |
| @base-ui/react | ^1.6.0 |
| streamdown / @streamdown/code | ^2.5.0 / ^1.1.1 |
| lucide-react | ^1.27.0 |
| date-fns | ^4.4.0 |
| recharts | ^3.8.0 |
| typescript | ^5 |
| eslint / eslint-config-next | ^9 / 16.2.12 |

Infrastructure: `docker-compose.yml` runs `pgvector/pgvector:pg16`. The Postgres 16.16 and pgvector 0.8.7 versions were checked by the project owner; they are not pinned in any file. `docker/postgres/init-extensions.sql` creates the `vector`, `hstore`, and `uuid-ossp` extensions.

## 4. Request flows

### 4a. OAuth login

1. `client/app/login/page.tsx:LoginContent` renders "Continue with GitHub". The link `href` is `getGithubLoginUrl()` (`client/lib/api.ts:getGithubLoginUrl`), which is `${API_BASE}/oauth2/authorization/github`. This is a full-page navigation to the backend, not a `fetch`.
2. `BE/config/SecurityConfig.java:securityFilterChain` enables `oauth2Login`. Spring Security redirects to GitHub and handles the callback at `/login/oauth2/code/github`, which is `permitAll`.
3. The userinfo step calls `BE/security/GithubOAuth2UserService.java:loadUser`. It delegates to `DefaultOAuth2UserService`, then calls `BE/services/UserService.java:upsertFromGitHub`.
4. `UserService.upsertFromGitHub` encrypts the GitHub access token with `tokenEncryptor.encrypt(...)`. The `TextEncryptor` bean comes from `BE/config/CryptoConfig.java:tokenEncryptor` (`Encryptors.text(password, salt)`). It finds the user by `githubId` or creates one, then saves it. `loadUser` returns `BE/security/AppUserPrincipal.java`.
5. On success, `SecurityConfig.java:oauth2SuccessHandler` redirects to `${app.frontend-url}/auth/callback`. On failure it redirects to `${app.frontend-url}/login?error=oauth_failed`.
6. The authenticated principal is stored in the servlet HTTP session. The session policy is `IF_REQUIRED`. There is no JWT. The session cookie name is not set anywhere in the repo (see section 7).
7. `client/proxy.ts:proxy` lets `/auth/callback` through. `client/app/auth/callback/page.tsx` calls `useCurrentUser()` (`client/hooks/use-auth.ts`), which calls `api.me()` (`GET /api/auth/me`, with `credentials: "include"`). `BE/controllers/AuthController.java:me` calls `CurrentUser.require()` and returns `UserResponse`.
8. On success, `use-auth.ts:useCurrentUser` calls `setAuthCookie(true)`, which sets a JavaScript-written cookie `devpilot_auth=1`. The callback page then replaces the route with `/dashboard`. If the user lookup fails, it goes to `/login?error=session`.
9. Route gating: `client/proxy.ts:proxy` redirects `/dashboard` and `/chat` to `/login` when `devpilot_auth` is missing, and redirects `/login` to `/dashboard` when it is present. This cookie is only a UI hint. It is not `httpOnly`, and the real check is the backend. `SecurityConfig` requires authentication for `/api/**` and returns 401 through `HttpStatusEntryPoint`.
10. Logout: `use-auth.ts:useLogout` calls `POST /api/auth/logout`. Spring's logout filter (`SecurityConfig.java:logout`) invalidates the session and returns 204. The client then clears `devpilot_auth`.
11. CORS is set in `BE/config/CorsConfig.java:corsConfigurationSource`. Allowed origins come from `app.cors.allowed-origins`, and `allowCredentials` is `true`.

Note: `AuthController.loginUrl` returns the path `/oauth2/authorization/github`, but the client does not call that endpoint.

### 4b. Repo sync

1. `client/hooks/use-repos.ts:useRepos` first calls `api.listRepos(false)` (`GET /api/repos?refresh=false`). It calls `api.listRepos(true)` only if the stored list is empty. The "sync" action (`useRefreshRepos`) calls `api.listRepos(true)` directly.
2. `BE/controllers/RepoController.java:list` (`refresh` defaults to `true`) calls `RepoService.syncAndListRepos(userId)` when refreshing, or `listStored(userId)` when not.
3. `BE/services/RepoService.java:syncAndListRepos` (`@Transactional`) loads the user through `UserService.requiredById`, decrypts the token through `UserService.decryptAccessToken`, and calls `GithubApiClient.listUserRepos(token)`.
4. `BE/services/github/GithubApiClient.java:listUserRepos` calls `GET https://api.github.com/user/repos` with `affiliation=owner,collaborator,organization_member`, `sort=updated`, `per_page=100`, and `page` from 1. It stops on an empty page or a page with fewer than 100 items, and the loop is capped by `while (page <= 10)`. The effective limit is 1000 repos, and nothing reports when the cap is hit.
5. For each remote repo, `syncAndListRepos` finds the existing row by `(userId, githubRepoId)` or creates one, sets the fields, and saves it. Repos that no longer appear on GitHub are not deleted or marked.
6. The result is sorted by `fullName` and returned as `RepositoryResponse` DTOs.

### 4c. Chunking and embedding (indexing)

1. The client's re-index button (`client/components/chat/chat-sidebar.tsx`) calls `useStartIndexing` (`client/hooks/use-repos.ts`). That calls `POST /api/repos/{id}/index`.
2. `BE/controllers/RepoController.java:index` calls `IndexingService.startIndexing(repoId, userId)` and then `IndexingService.indexAsync(repoId, userId)`. It returns HTTP 202 with the repo.
3. `startIndexing` (`BE/services/indexing/IndexingService.java:startIndexing`) rejects the request if the status is already `INDEXING`. Otherwise it sets `INDEXING`, zeroes the counters, clears the error, and saves. This write is committed before the async task is submitted.
4. `indexAsync` is `@Async("indexingExecutor")`. The executor is defined in `BE/config/AppConfig.java:indexingExecutor` with core size 2, max size 4, queue capacity 50, and thread prefix `index-`.
5. `doIndex` runs these steps:
   - Loads the repo and decrypts the user's token.
   - Calls `deleteExistingVectors(repoId)`, which runs `vectorStore.delete` with `eq("repoId", id)`. Failures are logged and ignored.
   - Calls `GithubApiClient.getRepoTree(token, owner, name, defaultBranch)`, which requests `GET /repos/{owner}/{repo}/git/trees/{branch}?recursive=1`.
   - Calls `listIndexableFiles(tree)`. It keeps entries with `type == "blob"` that pass `CodeFileFilter.isEligible(path, size, maxFileBytes)`.
   - Calls `updateProgress` with the total file count.
   - For each file, calls `GithubApiClient.getFileContent`, which issues one `GET /repos/{o}/{r}/contents/{path}` request and base64-decodes the body. Then it calls `CodeChunker.chunkFile(repoId, path, content)`.
   - Adds chunks to a batch. When the batch reaches `VECTOR_BATCH_SIZE` = 32, it calls `vectorStore.add(batch)`. Embeddings are computed inside the pgvector store's `add`.
   - Catches per-file exceptions and logs them as "Skipping file".
   - Writes progress every `PROGRESS_EVERY_N_FILES` = 5 files.
   - Calls `GitHubRateLimiter.pause()`, a fixed sleep of `app.github.api-delay-ms` (default 50 ms), after every file.
   - Flushes the remaining batch and calls `markReady`, which sets `READY`, `indexedAt`, and the counts.
6. Any exception that escapes `doIndex` is caught in `indexAsync`, which calls `markFailed`. That truncates the message to 2000 characters.
7. `CodeFileFilter.isEligible` (`BE/services/indexing/CodeFileFilter.java:isEligible`) skips paths with any segment in `SKIP_DIR_PARTS` (`node_modules`, `.git`, `dist`, `build`, `target`, `.next`, `vendor`, `__pycache__`, `.idea`, `.vscode`, `coverage`, `out`). It skips the lock files in `SKIP_FILENAMES`, dotfiles, and files larger than `app.indexing.max-file-bytes` (default 102400). It keeps only extensions in `ALLOWED_EXTENSIONS`, plus `Dockerfile` and `Makefile`.
8. `CodeChunker.chunkFile` (`BE/services/indexing/CodeChunker.java:chunkFile`):
   - Detects the language from the extension (`CodeFileFilter.detectLanguage`).
   - Builds one `Document` whose text is `"// File: " + path + "\n" + content`.
   - Splits it with `TokenTextSplitter`, whose chunk size is `max(50, app.indexing.chunk-size / 4)`. The default is 800 / 4 = 200 tokens.
   - Gives each chunk the metadata `repoId`, `filePath`, `language`, and `chunkIndex`.
   - Sets no `startLine` or `endLine`.

### 4d. Retrieval

1. `BE/services/ChatService.java:streamReply` calls `CodeContextRetriever.retrieve(repo.getId(), userContent)`.
2. `BE/services/ai/CodeContextRetriever.java:retrieve` builds `FilterExpressionBuilder().eq(METADATA_REPO_ID, repoId)` and a `SearchRequest` with `query = question`, `topK = RagSettings.TOP_K_CHUNKS` (8), and that filter. It calls `vectorStore.similaritySearch(search)`.
3. Citations are built with `CitationMapper::fromDocument` and de-duplicated with `distinct()`. The context text is the chunk texts joined with `"\n\n---\n\n"`. If the text is empty, it becomes `"(no matching code chunks found)"`.
4. The search is pure vector similarity. There is no keyword or identifier matching.

### 4e. LLM answer with citations

1. `BE/services/ai/ChatPromptBuilder.java:systemPrompt(repoFullName)` returns the system prompt. It tells the model to answer only from the context, to say when it is unsure, and to cite file paths and line ranges.
2. `ChatPromptBuilder.userPrompt(codeContext, question)` returns `"Code context:\n..."` followed by `"User question:\n..."`.
3. `BE/services/ai/CitationMapper.java:fromDocument` maps metadata `filePath`, `startLine`, `endLine`, and `language` to `BE/dto/CitationDto.java`. Because the chunker never writes `startLine` or `endLine`, those fields are always null. The context text has no line numbers either, so the model cannot cite line ranges.
4. The citations are stored on the assistant `ChatMessage` as JSON through `CitationMapper.toJson`, and read back with `fromJson`.

### 4f. Streaming chat

1. `BE/controllers/ChatController.java:sendMessage` handles `POST /api/chat/sessions/{id}/messages` with `produces = text/event-stream`. It returns the `SseEmitter` from `ChatService.streamReply`.
2. `ChatService.streamReply`:
   - Loads the session with `requireSession` and checks that the repo is `READY`.
   - Saves the user's `ChatMessage` before retrieval.
   - Runs retrieval (4d) and builds prompts (4e).
   - Calls `ChatStreamHandler.stream(sessionId, userMessageDto, citations, systemPrompt, userPrompt)`.
3. `BE/services/ai/ChatStreamHandler.java:stream` creates `SseEmitter(RagSettings.STREAM_TIMEOUT_MS)` (180 s). It sends the `user_message` event. Then it calls `ChatClient.builder(chatModel).build().prompt().system(...).user(...).stream().content()` and subscribes:
   - `appendToken` sends each token as an event named `token`, with the data encoded as JSON (`MediaType.APPLICATION_JSON`), and appends it to a `StringBuilder`.
   - `doOnError` logs the error and calls `completeWithError`.
   - `doOnComplete` calls `completeStream`, which saves the assistant `ChatMessage` with its citations, sends `assistant_message`, sends `done` with the data `[DONE]`, and completes the emitter.
4. Client side, `client/lib/stream-chat.ts:streamChatMessage` uses `fetch` with `POST`, `credentials: "include"`, and the body `{ content }`. It does not use `EventSource`, which cannot send a POST body. It reads `res.body.getReader()` and decodes with `TextDecoder({ stream: true })`.
   - It accumulates text in `buffer` and splits it on `"\n\n"`. The last piece stays in the buffer.
   - For each block, it reads `event:` (default `message`) and collects the `data:` lines, joined with `\n`.
   - `token` → `JSON.parse` → string → `onToken`. `user_message` and `assistant_message` → `JSON.parse` → `ChatMessage`. `done` → `onDone`. Other events, including the `[DONE]` payload, are ignored.
   - After the loop ends, it calls `onDone` again.
5. `client/hooks/use-chat.ts:useStreamChat.send` inserts an optimistic user message into the TanStack cache for `queryKeys.chat.messages(sessionId)`. It appends tokens to the `streamText` state. On `user_message` it replaces the optimistic message with the server version. On `assistant_message` it appends the message to the cache and clears `streamText`. On a non-abort error it shows a toast and removes the optimistic message.

### 4g. Sessions

1. Create: `client/components/chat/chat-sidebar.tsx` "New chat" calls `useCreateChatSession(repo.id).mutate("New chat")`. That calls `POST /api/chat/sessions` → `ChatController.createSession` → `ChatService.createSession`. The service checks ownership with `repoService.requireOwned` and requires `READY`, otherwise it returns 400. The default title is `"Chat with " + fullName` when no title is given. On success the client invalidates the session list and sets the message cache to `[]`.
2. List: the sidebar calls `useChatSessions(repo.id, ready)`, which is enabled only when the repo is `READY`. That calls `GET /api/chat/sessions?repositoryId=` → `ChatController.listSessions` → `ChatService.listSessions`. The service checks repo ownership, then calls `ChatSessionRepository.findByUserIdAndRepositoryIdOrderByCreatedAtDesc`.
3. Messages: `GET /api/chat/sessions/{id}` → `ChatController.getMessages` → `ChatService.getMessages` → `requireSession` (`findByIdAndUserId`), then `ChatMessageRepository.findBySessionIdOrderByCreatedAtAsc`. Each message's citations are parsed from stored JSON.
4. Selecting a session in the sidebar calls `onSelectSession(id)`. The sidebar itself does not load messages; that is done by `useChatMessages` (`client/hooks/use-chat.ts`).

## 5. Database schema and indexes

Schema is meant to be created by Hibernate (`spring.jpa.hibernate.ddl-auto`). That property is not set in any file in the repo because `application.properties` is missing (see section 7). The entities below are the source of truth for the columns.

Entities have no `@ManyToOne` or `@JoinColumn` mappings. The `user_id`, `repository_id`, and `session_id` columns are plain UUIDs, so **no foreign key constraints are generated**.

**users** (`BE/entity/User.java`)
- `id` uuid, primary key (`GenerationType.UUID`)
- `github_id` bigint, not null, unique
- `github_username` varchar(100), not null
- `display_name` varchar(200), not null
- `avatar_url` varchar(500)
- `access_token` TEXT, not null (encrypted with `TextEncryptor`)
- `token_scopes` varchar(500)
- `created_at` timestamp, not null

**repositories** (`BE/entity/Repository.java`)
- `id` uuid, primary key
- `user_id` uuid, not null
- `github_repo_id` bigint, not null
- `owner` varchar(100), not null
- `name` varchar(200), not null
- `full_name` varchar(300), not null
- `is_private` boolean, not null
- `default_branch` varchar(100), not null
- `language` varchar(100)
- `html_url` varchar(500)
- `description` TEXT
- `index_status` varchar(20), not null (enum as string: `PENDING`, `INDEXING`, `READY`, `FAILED`)
- `indexed_at` timestamp
- `chunk_count`, `files_total`, `files_processed` int, not null
- `error_message` TEXT
- `created_at`, `updated_at` timestamp, not null
- Unique constraint `(user_id, github_repo_id)`. Postgres backs it with a unique index whose leading column is `user_id`, so it also serves `findByUserIdOrderByFullNameAsc` partially. Sorting by `full_name` is not covered by the index.

**chat_sessions** (`BE/entity/ChatSession.java`)
- `id` uuid, primary key
- `user_id` uuid, not null
- `repository_id` uuid, not null
- `title` varchar(200), not null
- `created_at` timestamp, not null
- Only the primary key index. `(user_id, repository_id)` has no index, though the list query filters on both.

**chat_messages** (`BE/entity/ChatMessage.java`)
- `id` uuid, primary key
- `session_id` uuid, not null
- `role` varchar(20), not null (`USER` or `ASSISTANT`)
- `content` TEXT, not null
- `citations` TEXT (JSON array of `CitationDto`)
- `created_at` timestamp, not null
- Only the primary key index. There is no index on `session_id`, though every message query filters on it.

**Vector table** (created by Spring AI `PgVectorStore`, not by Hibernate). Per the project owner's verification against the `spring-ai-pgvector-store` 2.0.0 jar, the defaults are:

```
vector_store (
  id        uuid primary key,
  content   text,
  metadata  json,          -- json, not jsonb
  embedding vector(N)      -- N = embedding dimension; not set in repo config
)
HNSW index spring_ai_vector_index on embedding, cosine distance
```

- No index on `metadata->>'repoId'`. Filtering by `repoId` uses a JSON path expression, which cannot use an index on that key.
- `metadata` is `json`, not `jsonb`.

## 6. Where Redis is used

Redis is not used. There is no Redis dependency in `backend/pom.xml`, no Redis or cache configuration in the backend, and no Redis code. The only match in the client is a `SiRedis` icon in `client/components/icons/language-icon.tsx`, which displays a language logo and has no connection to a Redis server.

## 7. How to run it

1. Start Postgres:

   ```
   docker compose up -d
   ```

   This starts `devpilot-postgres` on host port **5433** (container 5432), database `devpilot`, user `postgres`, password `postgres`, and runs `docker/postgres/init-extensions.sql`.

2. Configure the backend. The original repo had **no `application.properties`** (it was gitignored), so a clean clone could not start. This fork adds an env-driven `backend/src/main/resources/application.properties` and a root `.env.example`:

   ```
   cp .env.example .env    # fill in TOKEN_ENCRYPTOR_*, GitHub OAuth app, and either OPENAI_API_KEY or Ollama models
   ```

   Keys the original code reads: `app.cors.allowed-origins`, `app.frontend-url`, `app.token-encryptor-password`, `app.token-encryptor-salt` (hex), `app.github.api-delay-ms`, `app.indexing.chunk-size`, `app.indexing.max-file-bytes`, `spring.security.oauth2.client.registration.github.*` (callback `http://localhost:8080/login/oauth2/code/github`), `spring.ai.openai.api-key`, and the datasource. `SecurityConfig` deletes a `DEVPILOT_SESSION` cookie on logout, so the fork sets `server.servlet.session.cookie.name=DEVPILOT_SESSION`. The vector table dimension must match the embedding model (1536 for `text-embedding-3-small`, 768 for `nomic-embed-text`).

3. Run the backend:

   ```
   cd backend && ./mvnw spring-boot:run
   ```

   Port 8080 is the default that the client expects.

4. Run the frontend:

   ```
   cd client && npm install && npm run dev
   ```

   The dev server is on port 3000 by default. Set `NEXT_PUBLIC_API_BASE_URL` if the backend is not on `http://localhost:8080`.

5. Tests: `backend/src/test/java/devPilot/backend/BackendApplicationTests.java` contains one test, `contextLoads`, a `@SpringBootTest`. It needs a live datasource and the configuration above.

## 8. Weaknesses and bugs

Each item was checked against the code. Items marked "library" depend on Spring AI behavior, which this repo does not contain.

**Retrieval and chunking**

- **No line numbers in citations.** `CodeChunker.java:baseMetadata` (lines 49-55) and `withChunkIndex` (57-69) never set `startLine` or `endLine`. `CitationMapper.java:fromDocument` (24-31) therefore always returns null line ranges. `ChatPromptBuilder.java:systemPrompt` (line 22) asks the model to cite line ranges, but the context text has none.
- **File path header only in the first chunk.** `CodeChunker.java:chunkFile` (line 39) prepends `// File: path` to the whole file before splitting. Only the first chunk contains it, so later chunks are embedded without their file path.
- **Fixed-size token windows** (`CodeChunker.java:chunkFile`, lines 25-29). `TokenTextSplitter` cuts at token counts, so functions and classes are split arbitrarily. The "~4 characters per token" conversion is a guess, not a measurement.
- **Pure vector search.** `CodeContextRetriever.java:retrieve` (lines 22-49) has no keyword or identifier matching, so exact symbol names are only found if the embedding happens to match.
- **repoId filter applied after the HNSW scan (library).** The filter is built at `CodeContextRetriever.java:retrieve` lines 23-25. Spring AI's `PgVectorStore` (2.0.0, inspected from the jar) turns it into a jsonpath predicate on the `metadata` `json` column, which Postgres applies to the rows the HNSW index scan returns (`hnsw.ef_search` defaults to 40). With many repos in one table, a single repo's top-K can be incomplete.
- **No conversation history.** `ChatService.java:streamReply` passes only the current `userContent` (lines 107 and 111) to retrieval and the prompt. Each question is answered independently.
- **Stale RagSettings javadoc.** `BE/services/ai/RagSettings.java:10` refers to `devPilot.backend.service.indexing.CodeChunker`. The real package is `devPilot.backend.services.indexing`.

**Indexing**

- **Truncated trees ignored.** `GithubApiClient.getRepoTree` returns the raw map, and `IndexingService.java:listIndexableFiles` (lines 123-138) never reads the `truncated` flag. Large repos are indexed partially with no error.
- **One request per file plus a fixed sleep.** `IndexingService.java:doIndex` (lines 92-112) calls `GithubApiClient.getFileContent` for each file, then `rateLimiter.pause()` (line 111, default 50 ms). This is N+1 API calls, which is slow and uses rate limit quota.
- **Re-index deletes first.** `IndexingService.java:doIndex` (line 80) deletes all vectors for the repo before fetching anything. While the status is `INDEXING`, the repo cannot be chatted with (`ChatService.java:streamReply` line 95). A failure partway through leaves a partial index.
- **Delete failures are swallowed.** `IndexingService.java:deleteExistingVectors` (lines 140-147) logs and ignores exceptions. If the delete fails, the old vectors stay and the new ones are added, so the index has duplicates.
- **Stuck `INDEXING` status.** `RepoController.java:index` calls `startIndexing` (which commits `INDEXING`) and then `indexAsync`. If the `indexingExecutor` rejects the task (max 4 threads, queue 50, see `AppConfig.java:indexingExecutor`), the request fails, but the row stays `INDEXING`. `startIndexing` then refuses new attempts with 400. No code resets `INDEXING` rows on startup.
- **Not atomic check-then-set.** `IndexingService.java:startIndexing` (lines 51-61) checks `INDEXING` and sets it without a lock or a conditional update. Two concurrent requests can both pass the check.
- **Self-invocation bypasses `@Transactional`.** `updateProgress` (line 149), `markReady` (line 168), and `markFailed` (line 183) are `protected` and called from the same class (`doIndex` and `indexAsync`), so the Spring proxy is never used. The class imports `jakarta.transaction.Transactional` (line 25), not Spring's annotation. Each `repositoryRepository.save` still commits on its own.
- **Repo cap.** `GithubApiClient.listUserRepos` stops after 10 pages (1000 repos) with no message.
- **Removed repos stay.** `RepoService.syncAndListRepos` never deletes or flags repos that GitHub no longer returns.

**GitHub client**

- **Shared builder mutated on every call.** `GithubApiClient.java:client` (lines 86-94) calls `baseUrl(...)` and `defaultHeader(...)` directly on the singleton `RestClient.Builder` bean from `AppConfig.java:restClientBuilder` (lines 14-17). In Spring Framework 7 `defaultHeader` replaces the value rather than appending (checked in spring-web 7.0.11), so headers do not pile up. However, the shared builder keeps the last user's GitHub token, so any other client built from that bean would send it. Two concurrent requests can also interleave between `defaultHeader` and `build()`, so one user's request can go out with another user's token. Fixed in this fork with `restClientBuilder.clone()`, covered by `GithubApiClientTest`.

**Chat**

- **User message saved before the LLM call.** `ChatService.java:streamReply` (line 100) saves the user message before retrieval and generation. If the model call fails, the question stays in history with no answer. `ChatStreamHandler.java:completeStream` saves the assistant message only on success.
- **Errors are not sent as events.** `ChatStreamHandler.java:stream` calls `completeWithError` on failure but sends no error event. In `client/lib/stream-chat.ts` the stream simply ends, and the loop then calls `onDone`.
- **`onDone` runs twice on success.** `stream-chat.ts` calls `handlers.onDone?.()` on the `done` event (line 81) and again after the read loop (line 91).
- **Parse errors are dropped.** `client/hooks/use-chat.ts:useStreamChat` does not pass an `onError` handler, so JSON parse errors in `stream-chat.ts` are silently ignored.
- **Session title overflow.** `BE/entity/ChatSession.java` limits `title` to varchar(200). `BE/dto/CreateChatSessionRequest.java` has no size constraint on `title`. A longer title fails the insert and returns 500 through the generic handler.
- **Streaming timeout.** `RagSettings.STREAM_TIMEOUT_MS` (180 s) closes the emitter after that time, whether or not the model has finished.

**Security and errors**

- **CSRF disabled with cookie sessions.** `SecurityConfig.java:securityFilterChain` calls `csrf.disable()` (line 36), and `CorsConfig.java` sets `allowCredentials(true)` (line 27). Cookie-authenticated POSTs (for example repo indexing and chat messages) have no CSRF protection beyond the CORS origin list.
- **Raw error messages returned.** `BE/exceptions/GlobalExceptionHandler.java:handleGeneric` (lines 40-43) returns `ex.getMessage()` to the client for any unhandled exception.
- **Non-httpOnly auth cookie.** `client/hooks/use-auth.ts:setAuthCookie` writes `devpilot_auth` from JavaScript without `httpOnly`. `client/proxy.ts` uses it for routing only, so the real protection is the backend session, but the cookie gives the client no security value.
- **Unused endpoint.** `AuthController.loginUrl` returns a path that the client does not call. The client builds the URL itself with `getGithubLoginUrl`.

**Schema and project setup**

- **No indexes for the main queries.** `chat_messages.session_id` and `chat_sessions(user_id, repository_id)` have no index. `metadata->>'repoId'` on the vector table has no index.
- **No foreign keys.** Entities declare no relations, so orphaned rows are possible if rows are removed.
- **Missing configuration.** `application.properties` was not in the repo and was gitignored, so the project did not start from a clean clone. Fixed in this fork.
- **Maven wrapper not executable.** `backend/mvnw` was committed without the executable bit. Fixed in this fork.
- **Single test.** `BackendApplicationTests.contextLoads` is the only test and needs a live database.
- **No Redis or caching.** Nothing in the backend caches. Each chat request runs the vector query, and each repo sync (`refresh=true`) calls GitHub.

## 9. Notes on verification

- File and method references were read from the original source (commit `d55b3b5`). Line numbers refer to that commit.
- Vector-table defaults (HNSW, cosine, `metadata json`) were confirmed by inspecting the `spring-ai-pgvector-store` 2.0.0 jar and by `\d vector_store` on a running instance.
- The app was started locally (Ollama provider): `/api/auth/me` returns 401 unauthenticated, and `/oauth2/authorization/github` redirects to GitHub. A full OAuth login was not run (no GitHub OAuth app credentials).
- The shared-builder token leak is reproduced by `GithubApiClientTest.getRepoTree_leavesSharedBuilderUntouched`, which fails on the original code. The concurrent race and the stuck-`INDEXING` case were derived by reading the code, not reproduced.
