# Benchmark results: repo-scoped

- Git SHA: 566dfa6
- Timestamp: 2026-12-15T05:42:30.685368Z
- embeddingProvider: ollama
- embeddingModel: nomic-embed-text
- chatProvider: ollama
- chatModel: qwen3:4b
- topK: 8
- os: Mac OS X aarch64
- cpus: 10
- retrievalPasses: 3
- Questions: 40

## Index size

| Repo | Commit | Files indexed | Chunks | Index time (s) |
|---|---|---|---|---|
| pallets/itsdangerous | 096c8d4 | 34 | 79 | 3.1 |
| gin-gonic/gin | 75ccf94 | 109 | 620 | 32.1 |
| expressjs/express | 1faf228 | 193 | 584 | 25.5 |
| pallets/flask | ab81496 | 145 | 591 | 23.5 |
| **Total** |  | 481 | 1874 | 84.2 |

Rows in vector_store: 1874

## Retrieval quality

| Subset | N | Hit@1 | Hit@5 | MRR |
|---|---|---|---|---|
| All | 40 | 0.600 | 0.850 | 0.706 |
| conceptual | 20 | 0.650 | 0.850 | 0.733 |
| identifier | 20 | 0.550 | 0.850 | 0.679 |
| expressjs/express | 10 | 0.400 | 0.700 | 0.550 |
| gin-gonic/gin | 10 | 0.500 | 0.900 | 0.642 |
| pallets/flask | 10 | 0.700 | 0.800 | 0.733 |
| pallets/itsdangerous | 10 | 0.800 | 1.000 | 0.900 |

## Latency

| Metric | p50 (ms) | p95 (ms) | max (ms) | samples |
|---|---|---|---|---|
| Retrieval, first ask (pass 1) | 39.7 | 103.1 | 265.1 | 40 |
| Retrieval, repeated ask (passes 2+) | 27.2 | 34.8 | 48.6 | 80 |
| Time to first token | 1674.6 | 3735.8 | 4602.7 | 20 |
| Retrieval part of TTFT flow | 52.9 | 117.4 | 120.5 | 20 |

## Citations

Citations with line ranges: 100.0% (320/320)

## Per-question results

| id | kind | rank | top-3 retrieved files |
|---|---|---|---|
| itsdangerous-01 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/serializer.py |
| itsdangerous-02 | identifier | 1 | src/itsdangerous/signer.py, tests/test_itsdangerous/test_signer.py, src/itsdangerous/exc.py |
| itsdangerous-03 | identifier | 1 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, src/itsdangerous/signer.py |
| itsdangerous-04 | conceptual | 1 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, tests/test_itsdangerous/test_timed.py |
| itsdangerous-05 | conceptual | 1 | src/itsdangerous/url_safe.py, src/itsdangerous/serializer.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-06 | identifier | 1 | src/itsdangerous/serializer.py, src/itsdangerous/url_safe.py, tests/test_itsdangerous/test_serializer.py |
| itsdangerous-07 | conceptual | 1 | src/itsdangerous/serializer.py, src/itsdangerous/timed.py, src/itsdangerous/signer.py |
| itsdangerous-08 | conceptual | 1 | src/itsdangerous/signer.py, src/itsdangerous/timed.py, src/itsdangerous/serializer.py |
| itsdangerous-09 | identifier | 2 | src/itsdangerous/url_safe.py, src/itsdangerous/encoding.py, src/itsdangerous/timed.py |
| itsdangerous-10 | identifier | 2 | src/itsdangerous/timed.py, src/itsdangerous/exc.py, tests/test_itsdangerous/test_signer.py |
| flask-01 | conceptual | null | src/flask/sansio/scaffold.py, src/flask/app.py, tests/test_blueprints.py |
| flask-02 | identifier | 1 | src/flask/sansio/app.py, src/flask/app.py, src/flask/wrappers.py |
| flask-03 | identifier | 1 | src/flask/cli.py, src/flask/app.py, src/flask/sansio/app.py |
| flask-04 | identifier | 1 | src/flask/config.py, src/flask/cli.py, src/flask/app.py |
| flask-05 | identifier | 3 | src/flask/cli.py, src/flask/app.py, src/flask/helpers.py |
| flask-06 | identifier | null | src/flask/sansio/blueprints.py, src/flask/sansio/app.py |
| flask-07 | conceptual | 1 | src/flask/app.py, src/flask/helpers.py, src/flask/views.py |
| flask-08 | conceptual | 1 | src/flask/app.py, src/flask/helpers.py, src/flask/json/__init__.py |
| flask-09 | conceptual | 1 | src/flask/app.py, src/flask/sansio/app.py, tests/test_user_error_handler.py |
| flask-10 | conceptual | 1 | src/flask/helpers.py, src/flask/app.py, examples/tutorial/flaskr/blog.py |
| gin-01 | conceptual | 3 | routes_test.go, docs/doc.md, gin.go |
| gin-02 | conceptual | 3 | routes_test.go, tree.go, gin.go |
| gin-03 | identifier | 1 | context.go, docs/doc.md, gin.go |
| gin-04 | identifier | 1 | context.go, routergroup.go, gin.go |
| gin-05 | identifier | 1 | recovery.go, docs/doc.md, recovery_test.go |
| gin-06 | identifier | 1 | mode.go, mode_test.go, binding/form_mapping.go |
| gin-07 | conceptual | 2 | auth_test.go, auth.go |
| gin-08 | conceptual | 1 | routergroup.go, gin.go, docs/doc.md |
| gin-09 | identifier | 4 | response_writer.go, CODE_OF_CONDUCT.md, response_writer_test.go |
| gin-10 | conceptual | null | routes_test.go, docs/doc.md, routergroup.go |
| express-01 | conceptual | null | test/Router.js, test/app.router.js, examples/route-middleware/index.js |
| express-02 | identifier | null | test/app.head.js, lib/request.js, test/req.ips.js |
| express-03 | identifier | 1 | lib/utils.js, test/req.query.js, test/express.urlencoded.js |
| express-04 | conceptual | 2 | test/req.ip.js, lib/request.js, test/req.host.js |
| express-05 | conceptual | 1 | lib/response.js, test/res.redirect.js, test/express.static.js |
| express-06 | identifier | 2 | test/app.listen.js, lib/application.js, test/req.host.js |
| express-07 | conceptual | 1 | lib/view.js, test/app.render.js, examples/markdown/views/index.md |
| express-08 | identifier | 2 | test/app.use.js, lib/application.js, test/app.js |
| express-09 | conceptual | 1 | lib/utils.js, test/res.send.js, test/config.js |
| express-10 | identifier | null | test/res.json.js, test/res.jsonp.js, test/res.set.js |

