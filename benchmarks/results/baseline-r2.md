# Benchmark results: baseline-r2

- Git SHA: fc28440
- Timestamp: 2026-12-15T06:26:28.169851Z
- embeddingProvider: ollama
- embeddingModel: nomic-embed-text
- chatProvider: ollama
- chatModel: qwen2.5-coder:7b
- topK: 8
- os: Mac OS X aarch64
- cpus: 10
- retrievalPasses: 3
- loadAverageAtStart: 4.552734375
- Questions: 40

## Index size

| Repo | Commit | Files indexed | Chunks | Index time (s) |
|---|---|---|---|---|
| pallets/itsdangerous | 096c8d4 | 34 | 113 | 3.0 |
| gin-gonic/gin | 75ccf94 | 109 | 1105 | 31.0 |
| expressjs/express | 1faf228 | 193 | 946 | 27.0 |
| pallets/flask | ab81496 | 145 | 821 | 22.7 |
| **Total** |  | 481 | 2985 | 83.8 |

Rows in vector_store: 2985

## Retrieval quality

| Subset | N | Hit@1 | Hit@5 | MRR |
|---|---|---|---|---|
| All | 40 | 0.450 | 0.925 | 0.639 |
| conceptual | 20 | 0.350 | 0.900 | 0.589 |
| identifier | 20 | 0.550 | 0.950 | 0.689 |
| expressjs/express | 10 | 0.100 | 0.800 | 0.375 |
| gin-gonic/gin | 10 | 0.600 | 0.900 | 0.733 |
| pallets/flask | 10 | 0.500 | 1.000 | 0.690 |
| pallets/itsdangerous | 10 | 0.600 | 1.000 | 0.758 |

## Latency

| Metric | p50 (ms) | p95 (ms) | max (ms) | samples |
|---|---|---|---|---|
| Retrieval, first ask (pass 1) | 34.4 | 45.3 | 49.5 | 40 |
| Retrieval, repeated ask (passes 2+) | 34.6 | 43.4 | 58.8 | 80 |
| Time to first token | 7012.4 | 7504.0 | 7799.9 | 20 |
| Retrieval part of TTFT flow | 85.0 | 226.7 | 350.4 | 20 |

| Pass | p50 (ms) | p95 (ms) | load avg (1m) after pass | cache hit rate |
|---|---|---|---|---|
| 1 | 34.4 | 45.3 | 3.00 | n/a |
| 2 | 35.7 | 43.5 | 3.00 | n/a |
| 3 | 31.9 | 41.2 | 3.00 | n/a |

System load average (1 min) at start: 4.55.

Prompt size in the TTFT flow: median 6552 chars, max 7875 chars.

TTFT prompts start with a unique nonce, so Ollama cannot reuse a cached prompt prefix: every sample pays full prompt evaluation.

## Citations

Citations with line ranges: 0.0% (0/183)

## Per-question results

| id | kind | rank | top-3 retrieved files |
|---|---|---|---|
| itsdangerous-01 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/serializer.py |
| itsdangerous-02 | identifier | 1 | src/itsdangerous/signer.py, tests/test_itsdangerous/test_serializer.py, src/itsdangerous/timed.py |
| itsdangerous-03 | identifier | 1 | src/itsdangerous/timed.py, tests/test_itsdangerous/test_timed.py |
| itsdangerous-04 | conceptual | 1 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, tests/test_itsdangerous/test_timed.py |
| itsdangerous-05 | conceptual | 2 | src/itsdangerous/serializer.py, src/itsdangerous/url_safe.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-06 | identifier | 3 | src/itsdangerous/exc.py, tests/test_itsdangerous/test_serializer.py, src/itsdangerous/serializer.py |
| itsdangerous-07 | conceptual | 1 | src/itsdangerous/serializer.py, src/itsdangerous/timed.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-08 | conceptual | 2 | src/itsdangerous/timed.py, src/itsdangerous/signer.py, src/itsdangerous/serializer.py |
| itsdangerous-09 | identifier | 4 | src/itsdangerous/url_safe.py, src/itsdangerous/serializer.py, src/itsdangerous/__init__.py |
| itsdangerous-10 | identifier | 1 | src/itsdangerous/exc.py, src/itsdangerous/timed.py, src/itsdangerous/serializer.py |
| flask-01 | conceptual | 2 | src/flask/app.py, src/flask/sansio/app.py, src/flask/sansio/scaffold.py |
| flask-02 | identifier | 1 | src/flask/sansio/app.py, src/flask/app.py, src/flask/sansio/scaffold.py |
| flask-03 | identifier | 1 | src/flask/cli.py, src/flask/app.py, tests/test_instance_config.py |
| flask-04 | identifier | 1 | src/flask/config.py, src/flask/cli.py, src/flask/app.py |
| flask-05 | identifier | 5 | src/flask/app.py, tests/test_helpers.py, src/flask/sansio/app.py |
| flask-06 | identifier | 1 | src/flask/helpers.py, src/flask/sansio/app.py, src/flask/sansio/blueprints.py |
| flask-07 | conceptual | 1 | src/flask/app.py, src/flask/views.py, src/flask/helpers.py |
| flask-08 | conceptual | 2 | src/flask/helpers.py, src/flask/app.py, src/flask/views.py |
| flask-09 | conceptual | 2 | tests/test_logging.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-10 | conceptual | 5 | tests/test_basic.py, tests/type_check/typing_route.py, src/flask/sessions.py |
| gin-01 | conceptual | 1 | gin.go, routes_test.go, context.go |
| gin-02 | conceptual | 2 | routes_test.go, gin.go, tree.go |
| gin-03 | identifier | 3 | gin.go, docs/doc.md, context.go |
| gin-04 | identifier | 1 | context.go, routergroup.go, CHANGELOG.md |
| gin-05 | identifier | 1 | recovery.go, docs/doc.md, recovery_test.go |
| gin-06 | identifier | 1 | mode.go, recovery_test.go, mode_test.go |
| gin-07 | conceptual | 1 | auth.go, auth_test.go |
| gin-08 | conceptual | 1 | routergroup.go, ginS/gins.go, docs/doc.md |
| gin-09 | identifier | 2 | response_writer.go, context.go, response_writer_test.go |
| gin-10 | conceptual | null | docs/doc.md, gin_integration_test.go, routes_test.go |
| express-01 | conceptual | null | test/Router.js, lib/router/index.js, test/app.options.js |
| express-02 | identifier | null | test/app.head.js, test/express.static.js, test/app.param.js |
| express-03 | identifier | 1 | lib/utils.js, test/req.query.js, test/express.urlencoded.js |
| express-04 | conceptual | 2 | test/req.ips.js, lib/request.js, test/req.hostname.js |
| express-05 | conceptual | 4 | test/res.redirect.js, test/express.static.js, test/acceptance/vhost.js |
| express-06 | identifier | 2 | test/app.listen.js, lib/application.js, test/req.hostname.js |
| express-07 | conceptual | 3 | test/res.render.js, test/app.render.js, lib/view.js |
| express-08 | identifier | 3 | test/app.use.js, test/express.static.js, lib/application.js |
| express-09 | conceptual | 2 | test/res.send.js, lib/utils.js, test/res.sendFile.js |
| express-10 | identifier | 3 | test/req.is.js, test/res.jsonp.js, lib/response.js |

