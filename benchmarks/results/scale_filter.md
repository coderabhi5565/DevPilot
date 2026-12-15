## Multi-tenant filtered search (92535 rows, 30 noisy copies per chunk)

| Query | Avg rows returned (of 8) | Queries with full top-8 | Recall@8 vs exact | p50 ms | p95 ms | Used HNSW |
|---|---|---|---|---|---|---|
| Original (jsonpath filter on json metadata) | 1.20 | 0% | 0.141 | 1.13 | 2.63 | 100% |
| Repo-scoped (indexed repo_id + iterative scan) | 8.00 | 100% | 1.000 | 1.69 | 2.21 | 0% |
| Exact (seq scan, ground truth) | 8 | 100% | 1.000 | 5.85 | 8.78 | 0% |
