# Benchmark results: hybrid-r2

- Git SHA: 0c5227d
- Timestamp: 2026-12-15T06:35:34.579008Z
- embeddingProvider: ollama
- embeddingModel: nomic-embed-text
- chatProvider: ollama
- chatModel: qwen2.5-coder:7b
- topK: 8
- os: Mac OS X aarch64
- cpus: 10
- retrievalPasses: 3
- loadAverageAtStart: 4.91748046875
- Questions: 40

## Index size

| Repo | Commit | Files indexed | Chunks | Index time (s) |
|---|---|---|---|---|
| pallets/itsdangerous | 096c8d4 | 34 | 79 | 4.5 |
| gin-gonic/gin | 75ccf94 | 109 | 620 | 34.8 |
| expressjs/express | 1faf228 | 193 | 584 | 28.4 |
| pallets/flask | ab81496 | 145 | 591 | 24.1 |
| **Total** |  | 481 | 1874 | 91.8 |

Rows in vector_store: 1874

## Retrieval quality

| Subset | N | Hit@1 | Hit@5 | MRR |
|---|---|---|---|---|
| All | 40 | 0.525 | 0.900 | 0.690 |
| conceptual | 20 | 0.600 | 0.900 | 0.733 |
| identifier | 20 | 0.450 | 0.900 | 0.647 |
| expressjs/express | 10 | 0.400 | 0.700 | 0.533 |
| gin-gonic/gin | 10 | 0.400 | 0.900 | 0.650 |
| pallets/flask | 10 | 0.600 | 1.000 | 0.728 |
| pallets/itsdangerous | 10 | 0.700 | 1.000 | 0.850 |

## Latency

| Metric | p50 (ms) | p95 (ms) | max (ms) | samples |
|---|---|---|---|---|
| Retrieval, first ask (pass 1) | 32.4 | 56.9 | 59.3 | 40 |
| Retrieval, repeated ask (passes 2+) | 39.8 | 55.8 | 77.2 | 80 |
| Time to first token | 11432.3 | 13764.5 | 14455.7 | 20 |
| Retrieval part of TTFT flow | 65.0 | 80.5 | 102.7 | 20 |

| Pass | p50 (ms) | p95 (ms) | load avg (1m) after pass | cache hit rate |
|---|---|---|---|---|
| 1 | 32.4 | 56.9 | 6.47 | n/a |
| 2 | 40.5 | 50.5 | 7.15 | n/a |
| 3 | 37.1 | 59.7 | 7.15 | n/a |

System load average (1 min) at start: 4.92.

Prompt size in the TTFT flow: median 10627 chars, max 12352 chars.

TTFT prompts start with a unique nonce, so Ollama cannot reuse a cached prompt prefix: every sample pays full prompt evaluation.

## Citations

Citations with line ranges: 100.0% (320/320)

## Per-question results

| id | kind | rank | top-3 retrieved files |
|---|---|---|---|
| itsdangerous-01 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/serializer.py |
| itsdangerous-02 | identifier | 1 | src/itsdangerous/signer.py, src/itsdangerous/exc.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-03 | identifier | 1 | src/itsdangerous/timed.py, tests/test_itsdangerous/test_timed.py, src/itsdangerous/serializer.py |
| itsdangerous-04 | conceptual | 1 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, src/itsdangerous/signer.py |
| itsdangerous-05 | conceptual | 1 | src/itsdangerous/url_safe.py, src/itsdangerous/serializer.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-06 | identifier | 2 | src/itsdangerous/url_safe.py, src/itsdangerous/serializer.py, src/itsdangerous/exc.py |
| itsdangerous-07 | conceptual | 1 | src/itsdangerous/serializer.py, src/itsdangerous/signer.py, src/itsdangerous/timed.py |
| itsdangerous-08 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/timed.py, tests/test_itsdangerous/test_signer.py |
| itsdangerous-09 | identifier | 2 | src/itsdangerous/url_safe.py, src/itsdangerous/encoding.py, tests/test_itsdangerous/test_url_safe.py |
| itsdangerous-10 | identifier | 2 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, src/itsdangerous/signer.py |
| flask-01 | conceptual | 3 | src/flask/sansio/scaffold.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-02 | identifier | 1 | src/flask/sansio/app.py, src/flask/app.py, src/flask/sansio/scaffold.py |
| flask-03 | identifier | 1 | src/flask/cli.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-04 | identifier | 1 | src/flask/config.py, src/flask/cli.py, tests/test_config.py |
| flask-05 | identifier | 4 | src/flask/cli.py, tests/test_cli.py, src/flask/app.py |
| flask-06 | identifier | 5 | src/flask/sansio/blueprints.py, src/flask/wrappers.py, tests/test_blueprints.py |
| flask-07 | conceptual | 1 | src/flask/app.py, src/flask/helpers.py, src/flask/wrappers.py |
| flask-08 | conceptual | 2 | src/flask/helpers.py, src/flask/app.py, tests/test_views.py |
| flask-09 | conceptual | 1 | src/flask/app.py, tests/test_user_error_handler.py, src/flask/sansio/scaffold.py |
| flask-10 | conceptual | 1 | src/flask/helpers.py, src/flask/sansio/app.py, examples/tutorial/flaskr/auth.py |
| gin-01 | conceptual | 2 | context.go, gin.go, routergroup.go |
| gin-02 | conceptual | 2 | tree.go, gin.go, routes_test.go |
| gin-03 | identifier | 2 | docs/doc.md, context.go, gin.go |
| gin-04 | identifier | 1 | context.go, routergroup.go, gin.go |
| gin-05 | identifier | 1 | recovery.go, recovery_test.go, docs/doc.md |
| gin-06 | identifier | 2 | mode_test.go, mode.go, debug_test.go |
| gin-07 | conceptual | 1 | auth.go, auth_test.go, response_writer_test.go |
| gin-08 | conceptual | 1 | routergroup.go, gin.go, docs/doc.md |
| gin-09 | identifier | 2 | response_writer.go, context.go, response_writer_test.go |
| gin-10 | conceptual | null | routes_test.go, routergroup.go, benchmarks_test.go |
| express-01 | conceptual | null | test/Router.js, examples/error/index.js |
| express-02 | identifier | null | test/app.head.js, test/app.router.js, test/app.options.js |
| express-03 | identifier | 1 | lib/utils.js, test/req.query.js, lib/middleware/query.js |
| express-04 | conceptual | 2 | test/req.ip.js, lib/request.js, test/req.ips.js |
| express-05 | conceptual | 1 | lib/response.js, test/express.static.js, test/res.redirect.js |
| express-06 | identifier | 1 | lib/application.js, test/req.protocol.js, test/app.listen.js |
| express-07 | conceptual | 1 | lib/view.js, test/app.render.js, test/res.render.js |
| express-08 | identifier | 2 | test/app.use.js, lib/application.js, test/res.download.js |
| express-09 | conceptual | 3 | test/res.send.js, test/config.js, lib/utils.js |
| express-10 | identifier | null | test/res.json.js, test/res.jsonp.js, test/res.send.js |

