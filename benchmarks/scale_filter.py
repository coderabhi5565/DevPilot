#!/usr/bin/env python3
"""Multi-tenant scale experiment for repo-filtered vector search.

Question: when one vector_store table holds many tenants' chunks, does a per-repo top-8
search still return 8 correct neighbours?

Setup (run after ./benchmarks/run.sh has indexed the 4 benchmark repos):
  1. Copy every indexed chunk COPIES times into a scratch table under fake "tenant" repo ids,
     adding small Gaussian noise to each embedding. This models other users indexing the same
     popular repos (forks/clones), which is the hard case for a post-filtered ANN search.
  2. Build an HNSW index (cosine) on the scratch table, like Spring AI's default.
  3. For each of the 40 benchmark questions (embedded with the same Ollama model), run:
       - exact:    seq scan + sort, filtered to the question's repo (ground truth top-8)
       - original: the query shape Spring AI's PgVectorStore issues
                   (metadata::jsonb @@ '$.repoId == "..."' ORDER BY embedding <=> q LIMIT 8)
       - scoped:   repo_id = ? on an indexed column, with hnsw.iterative_scan = strict_order
     and record rows returned, recall@8 vs exact, and server-side execution time
     (EXPLAIN ANALYZE).
The scratch table is dropped at the end. Usage:
  python3 -I benchmarks/scale_filter.py [COPIES]   (default 30)
Writes benchmarks/results/scale_filter.json and prints a markdown summary.
"""
import json
import os
import re
import statistics
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
COPIES = int(sys.argv[1]) if len(sys.argv) > 1 else 30
NOISE = 0.01
TABLE = "scale_vs"
OLLAMA = os.environ.get("OLLAMA_BASE_URL", "http://localhost:11434")
EMBED_MODEL = os.environ.get("OLLAMA_EMBEDDING_MODEL", "nomic-embed-text")
PG_CONTAINER = os.environ.get("PG_CONTAINER", "devpilot-postgres")


def psql(sql, tuples=True):
    args = ["docker", "exec", "-i", PG_CONTAINER, "psql", "-U", "postgres", "-d", "devpilot",
            "-v", "ON_ERROR_STOP=1", "-q"]
    if tuples:
        args += ["-tA"]
    out = subprocess.run(args, input=sql, capture_output=True, text=True)
    if out.returncode != 0:
        raise SystemExit("psql failed: " + out.stderr)
    return out.stdout


def embed(text):
    req = urllib.request.Request(
        OLLAMA + "/api/embed",
        data=json.dumps({"model": EMBED_MODEL, "input": text}).encode(),
        headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req) as r:
        return json.load(r)["embeddings"][0]


def vec(v):
    return "[" + ",".join(repr(float(x)) for x in v) + "]"


def ids_and_time(sql_prefix, query):
    """Runs EXPLAIN ANALYZE (for timing + plan) and the query itself (for ids)."""
    plan = psql(sql_prefix + "EXPLAIN (ANALYZE, FORMAT TEXT) " + query + ";")
    ms = float(re.search(r"Execution Time: ([\d.]+) ms", plan).group(1))
    uses_hnsw = "scale_vs_hnsw" in plan
    rows = psql(sql_prefix + query + ";").split()
    return rows, ms, uses_hnsw


def main():
    repos = dict(line.split("|") for line in psql(
        "select full_name, id from repositories where github_repo_id < 0;").split())
    questions = json.load(open(os.path.join(HERE, "questions.json")))

    print(f"building {TABLE}: real chunks + {COPIES} noisy tenant copies ...", file=sys.stderr)
    t0 = time.time()
    psql(f"""
    DROP TABLE IF EXISTS {TABLE};
    CREATE TABLE {TABLE} AS
      SELECT id, metadata, embedding FROM vector_store;
    INSERT INTO {TABLE} (id, metadata, embedding)
      SELECT uuid_generate_v4(),
             json_build_object('repoId', 'tenant-' || c || '-' || (metadata->>'repoId')),
             (SELECT array_agg(x + {NOISE} * (random() - 0.5)) FROM unnest(embedding::real[]) x)::vector
      FROM vector_store, generate_series(1, {COPIES}) c;
    ALTER TABLE {TABLE} ADD COLUMN repo_id text GENERATED ALWAYS AS (metadata->>'repoId') STORED;
    CREATE INDEX scale_vs_hnsw ON {TABLE} USING hnsw (embedding vector_cosine_ops);
    CREATE INDEX scale_vs_repo ON {TABLE} (repo_id);
    ANALYZE {TABLE};
    """)
    total = int(psql(f"select count(*) from {TABLE};"))
    build_s = time.time() - t0
    print(f"rows={total} build={build_s:.0f}s", file=sys.stderr)

    rows = []
    for q in questions:
        rid = repos[q["repo"]]
        v = vec(embed(q["question"]))
        order = f"ORDER BY embedding <=> '{v}'::vector LIMIT 8"
        exact, exact_ms, _ = ids_and_time(
            "SET enable_indexscan = off; SET enable_bitmapscan = off; ",
            f"SELECT id FROM {TABLE} WHERE repo_id = '{rid}' {order}")
        orig, orig_ms, orig_hnsw = ids_and_time(
            "",
            f"SELECT id FROM {TABLE} WHERE metadata::jsonb @@ '$.repoId == \"{rid}\"'::jsonpath {order}")
        scoped, scoped_ms, scoped_hnsw = ids_and_time(
            "SET hnsw.iterative_scan = strict_order; SET hnsw.ef_search = 40; ",
            f"SELECT id FROM {TABLE} WHERE repo_id = '{rid}' {order}")
        ex = set(exact)
        rows.append({
            "id": q["id"],
            "exactMs": exact_ms,
            "original": {"returned": len(orig), "recall": len(ex & set(orig)) / len(ex), "ms": orig_ms, "hnsw": orig_hnsw},
            "scoped": {"returned": len(scoped), "recall": len(ex & set(scoped)) / len(ex), "ms": scoped_ms, "hnsw": scoped_hnsw},
        })

    psql(f"DROP TABLE IF EXISTS {TABLE};")

    def pct(xs, p):
        xs = sorted(xs)
        return xs[max(0, -(-p * len(xs) // 100) - 1)]

    summary = {"copies": COPIES, "noise": NOISE, "rows": total, "buildSeconds": build_s, "questions": len(rows)}
    for variant in ("original", "scoped"):
        rs = [r[variant] for r in rows]
        summary[variant] = {
            "avgReturned": statistics.mean(r["returned"] for r in rs),
            "fullTop8Share": sum(r["returned"] == 8 for r in rs) / len(rs),
            "avgRecall": statistics.mean(r["recall"] for r in rs),
            "p50Ms": pct([r["ms"] for r in rs], 50),
            "p95Ms": pct([r["ms"] for r in rs], 95),
            "usedHnswShare": sum(r["hnsw"] for r in rs) / len(rs),
        }
    summary["exact"] = {"p50Ms": pct([r["exactMs"] for r in rows], 50), "p95Ms": pct([r["exactMs"] for r in rows], 95)}

    os.makedirs(os.path.join(HERE, "results"), exist_ok=True)
    with open(os.path.join(HERE, "results", "scale_filter.json"), "w") as f:
        json.dump({"summary": summary, "questions": rows}, f, indent=2)

    print(f"## Multi-tenant filtered search ({total} rows, {COPIES} noisy copies per chunk)\n")
    print("| Query | Avg rows returned (of 8) | Queries with full top-8 | Recall@8 vs exact | p50 ms | p95 ms | Used HNSW |")
    print("|---|---|---|---|---|---|---|")
    for variant, name in (("original", "Original (jsonpath filter on json metadata)"),
                          ("scoped", "Repo-scoped (indexed repo_id + iterative scan)")):
        s = summary[variant]
        print(f"| {name} | {s['avgReturned']:.2f} | {s['fullTop8Share']:.0%} | {s['avgRecall']:.3f} | "
              f"{s['p50Ms']:.2f} | {s['p95Ms']:.2f} | {s['usedHnswShare']:.0%} |")
    e = summary["exact"]
    print(f"| Exact (seq scan, ground truth) | 8 | 100% | 1.000 | {e['p50Ms']:.2f} | {e['p95Ms']:.2f} | 0% |")


if __name__ == "__main__":
    main()
