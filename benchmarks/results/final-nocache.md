# Benchmark results: final-nocache

- Git SHA: 8f9cb93
- Timestamp: 2026-12-15T06:19:33.240213Z
- embeddingProvider: ollama
- embeddingModel: nomic-embed-text
- chatProvider: ollama
- chatModel: qwen2.5-coder:7b
- topK: 8
- os: Mac OS X aarch64
- cpus: 10
- retrievalPasses: 3
- loadAverageAtStart: 2.48779296875
- Questions: 40

## Index size

| Repo | Commit | Files indexed | Chunks | Index time (s) |
|---|---|---|---|---|
| pallets/itsdangerous | 096c8d4 | 34 | 79 | 3.0 |
| gin-gonic/gin | 75ccf94 | 109 | 620 | 27.0 |
| expressjs/express | 1faf228 | 193 | 584 | 24.9 |
| pallets/flask | ab81496 | 145 | 591 | 21.1 |
| **Total** |  | 481 | 1874 | 75.9 |

Rows in vector_store: 1874

## Retrieval quality

| Subset | N | Hit@1 | Hit@5 | MRR |
|---|---|---|---|---|
| All | 40 | 0.550 | 0.900 | 0.692 |
| conceptual | 20 | 0.550 | 0.900 | 0.696 |
| identifier | 20 | 0.550 | 0.900 | 0.689 |
| expressjs/express | 10 | 0.400 | 0.700 | 0.533 |
| gin-gonic/gin | 10 | 0.500 | 0.900 | 0.658 |
| pallets/flask | 10 | 0.600 | 1.000 | 0.728 |
| pallets/itsdangerous | 10 | 0.700 | 1.000 | 0.850 |

## Latency

| Metric | p50 (ms) | p95 (ms) | max (ms) | samples |
|---|---|---|---|---|
| Retrieval, first ask (pass 1) | 27.0 | 40.6 | 59.1 | 40 |
| Retrieval, repeated ask (passes 2+) | 31.5 | 49.1 | 57.3 | 80 |
| Time to first token | 5179.4 | 12299.8 | 13310.8 | 20 |
| Retrieval part of TTFT flow | 55.6 | 83.1 | 123.4 | 20 |

| Pass | p50 (ms) | p95 (ms) | load avg (1m) after pass | cache hit rate |
|---|---|---|---|---|
| 1 | 27.0 | 40.6 | 2.64 | n/a |
| 2 | 32.5 | 49.4 | 2.64 | n/a |
| 3 | 29.9 | 44.8 | 2.99 | n/a |

System load average (1 min) at start: 2.49.

Prompt size in the TTFT flow: median 10813 chars, max 12305 chars.

## Citations

Citations with line ranges: 100.0% (320/320)

## Per-question results

| id | kind | rank | top-3 retrieved files |
|---|---|---|---|
| itsdangerous-01 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/serializer.py |
| itsdangerous-02 | identifier | 1 | src/itsdangerous/signer.py, tests/test_itsdangerous/test_serializer.py, src/itsdangerous/exc.py |
| itsdangerous-03 | identifier | 1 | src/itsdangerous/timed.py, tests/test_itsdangerous/test_timed.py, src/itsdangerous/serializer.py |
| itsdangerous-04 | conceptual | 1 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, src/itsdangerous/signer.py |
| itsdangerous-05 | conceptual | 2 | src/itsdangerous/serializer.py, src/itsdangerous/url_safe.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-06 | identifier | 2 | src/itsdangerous/url_safe.py, src/itsdangerous/serializer.py, src/itsdangerous/exc.py |
| itsdangerous-07 | conceptual | 1 | src/itsdangerous/serializer.py, src/itsdangerous/timed.py, src/itsdangerous/signer.py |
| itsdangerous-08 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/timed.py, tests/test_itsdangerous/test_signer.py |
| itsdangerous-09 | identifier | 1 | src/itsdangerous/encoding.py, src/itsdangerous/url_safe.py, tests/test_itsdangerous/test_url_safe.py |
| itsdangerous-10 | identifier | 2 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, src/itsdangerous/signer.py |
| flask-01 | conceptual | 3 | src/flask/sansio/scaffold.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-02 | identifier | 1 | src/flask/sansio/app.py, src/flask/app.py, src/flask/sansio/scaffold.py |
| flask-03 | identifier | 1 | src/flask/cli.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-04 | identifier | 1 | src/flask/config.py, src/flask/cli.py, tests/test_config.py |
| flask-05 | identifier | 4 | tests/test_cli.py, src/flask/cli.py, src/flask/app.py |
| flask-06 | identifier | 5 | src/flask/sansio/blueprints.py, src/flask/wrappers.py, tests/test_blueprints.py |
| flask-07 | conceptual | 1 | src/flask/app.py, src/flask/helpers.py, src/flask/wrappers.py |
| flask-08 | conceptual | 2 | src/flask/helpers.py, src/flask/app.py, tests/test_views.py |
| flask-09 | conceptual | 1 | src/flask/app.py, tests/test_user_error_handler.py, tests/test_basic.py |
| flask-10 | conceptual | 1 | src/flask/helpers.py, src/flask/sansio/app.py, tests/type_check/typing_route.py |
| gin-01 | conceptual | 4 | routes_test.go, context.go, routergroup.go |
| gin-02 | conceptual | 2 | tree.go, gin.go, routes_test.go |
| gin-03 | identifier | 3 | docs/doc.md, gin.go, context.go |
| gin-04 | identifier | 1 | context.go, routergroup.go, gin.go |
| gin-05 | identifier | 1 | recovery.go, recovery_test.go, docs/doc.md |
| gin-06 | identifier | 1 | mode.go, mode_test.go, binding/form_mapping.go |
| gin-07 | conceptual | 1 | auth.go, auth_test.go, response_writer_test.go |
| gin-08 | conceptual | 1 | routergroup.go, gin.go, docs/doc.md |
| gin-09 | identifier | 2 | response_writer.go, context.go, response_writer_test.go |
| gin-10 | conceptual | null | routes_test.go, benchmarks_test.go, routergroup.go |
| express-01 | conceptual | null | test/Router.js, examples/error/index.js |
| express-02 | identifier | null | test/app.head.js, test/app.router.js, test/app.route.js |
| express-03 | identifier | 1 | lib/utils.js, test/req.query.js, lib/middleware/query.js |
| express-04 | conceptual | 2 | test/req.ip.js, lib/request.js, test/req.ips.js |
| express-05 | conceptual | 1 | lib/response.js, test/res.redirect.js, test/express.static.js |
| express-06 | identifier | 1 | lib/application.js, test/req.protocol.js, test/app.listen.js |
| express-07 | conceptual | 1 | lib/view.js, test/app.render.js, test/res.render.js |
| express-08 | identifier | 2 | test/app.use.js, lib/application.js, test/app.js |
| express-09 | conceptual | 3 | test/res.send.js, test/config.js, lib/utils.js |
| express-10 | identifier | null | test/res.json.js, test/res.jsonp.js, test/res.send.js |

