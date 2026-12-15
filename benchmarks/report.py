#!/usr/bin/env python3
"""Render a benchmark results JSON file as Markdown.

Usage: python3 report.py <results.json>

The metric helpers in this module are shared with compare.py.
"""
import json
import math
import sys


def questions_of(data, kind=None, repo=None):
    qs = (data.get("retrieval") or {}).get("questions") or []
    if kind is not None:
        qs = [q for q in qs if q.get("kind") == kind]
    if repo is not None:
        qs = [q for q in qs if q.get("repo") == repo]
    return qs


def hit_at_1(qs):
    if not qs:
        return None
    return sum(1 for q in qs if q.get("rank") == 1) / len(qs)


def hit_at_5(qs):
    if not qs:
        return None
    return sum(1 for q in qs if q.get("rank") is not None and q["rank"] <= 5) / len(qs)


def mrr(qs):
    if not qs:
        return None
    return sum(1.0 / q["rank"] for q in qs if q.get("rank") is not None) / len(qs)


def percentile(values, p):
    """Nearest-rank percentile: sorted index = ceil(p/100 * n) - 1."""
    if not values:
        return None
    ordered = sorted(values)
    n = len(ordered)
    k = math.ceil(p * n / 100) - 1
    return ordered[min(max(k, 0), n - 1)]


def latency_samples(qs):
    """Return (cold, repeat): cold = first run of each question, repeat = runs 2..n."""
    cold = [q["latencyMs"][0] for q in qs if q.get("latencyMs")]
    repeat = [ms for q in qs for ms in (q.get("latencyMs") or [])[1:]]
    return cold, repeat


def ttft_samples(data):
    """Return (ttft_ms list, retrieval_ms list), or (None, None) if TTFT was not measured."""
    ttft = data.get("ttft")
    if ttft is None:
        return None, None
    samples = ttft.get("samples") or []
    return [s["ttftMs"] for s in samples], [s["retrievalMs"] for s in samples]


def citation_counts(qs):
    """Return (citations with line ranges, total citations)."""
    with_lines = sum(q.get("citationsWithLines", 0) for q in qs)
    total = sum(q.get("citations", 0) for q in qs)
    return with_lines, total


def fmt_ms(v):
    return "n/a" if v is None else f"{v:.1f}"


def fmt_rate(v):
    return "n/a" if v is None else f"{v:.3f}"


def fmt_pct(counts):
    num, den = counts
    return "n/a" if not den else f"{100.0 * num / den:.1f}%"


def summarize(data):
    """Flat dict of every headline metric, used by compare.py."""
    qs = questions_of(data)
    repos = (data.get("index") or {}).get("repos") or []
    cold, repeat = latency_samples(qs)
    ttft_vals, ret_vals = ttft_samples(data)
    return {
        "files": sum(r.get("filesTotal", 0) for r in repos) if repos else None,
        "chunks": sum(r.get("chunks", 0) for r in repos) if repos else None,
        "questions": len(qs),
        "hit1": hit_at_1(qs),
        "hit5": hit_at_5(qs),
        "mrr": mrr(qs),
        "hit5_conceptual": hit_at_5(questions_of(data, kind="conceptual")),
        "hit5_identifier": hit_at_5(questions_of(data, kind="identifier")),
        "cold_p50": percentile(cold, 50),
        "cold_p95": percentile(cold, 95),
        "repeat_p50": percentile(repeat, 50),
        "repeat_p95": percentile(repeat, 95),
        "ttft_p50": percentile(ttft_vals, 50) if ttft_vals is not None else None,
        "ttft_p95": percentile(ttft_vals, 95) if ttft_vals is not None else None,
        "retrieval_p50_ttft": percentile(ret_vals, 50) if ret_vals is not None else None,
        "citations": citation_counts(qs),
    }


def table(header, rows):
    lines = ["| " + " | ".join(header) + " |", "|" + "---|" * len(header)]
    lines += ["| " + " | ".join(str(c) for c in row) + " |" for row in rows]
    return lines


def render(data):
    out = []
    qs = questions_of(data)
    config = data.get("config") or {}
    index = data.get("index") or {}
    repos = index.get("repos") or []

    out.append(f"# Benchmark results: {data.get('label', '(no label)')}")
    out.append("")
    out.append(f"- Git SHA: {data.get('gitSha', 'n/a')}")
    out.append(f"- Timestamp: {data.get('timestamp', 'n/a')}")
    for key, value in config.items():
        out.append(f"- {key}: {value}")
    out.append(f"- Questions: {len(qs)}")
    out.append("")

    # Index size
    out.append("## Index size")
    out.append("")
    rows = [
        [r.get("repo", "n/a"), str(r.get("commit", ""))[:7], r.get("filesTotal", 0),
         r.get("chunks", 0), f"{r.get('indexSeconds', 0.0):.1f}"]
        for r in repos
    ]
    rows.append([
        "**Total**", "",
        sum(r.get("filesTotal", 0) for r in repos),
        sum(r.get("chunks", 0) for r in repos),
        f"{sum(r.get('indexSeconds', 0.0) for r in repos):.1f}",
    ])
    out += table(["Repo", "Commit", "Files indexed", "Chunks", "Index time (s)"], rows)
    out.append("")
    out.append(f"Rows in vector_store: {index.get('vectorRows', 'n/a')}")
    out.append("")

    # Retrieval quality
    out.append("## Retrieval quality")
    out.append("")
    subsets = [("All", questions_of(data)),
               ("conceptual", questions_of(data, kind="conceptual")),
               ("identifier", questions_of(data, kind="identifier"))]
    for repo in sorted({q.get("repo") for q in qs if q.get("repo")}):
        subsets.append((repo, questions_of(data, repo=repo)))
    rows = [[name, len(sub), fmt_rate(hit_at_1(sub)), fmt_rate(hit_at_5(sub)), fmt_rate(mrr(sub))]
            for name, sub in subsets]
    out += table(["Subset", "N", "Hit@1", "Hit@5", "MRR"], rows)
    out.append("")

    # Latency
    out.append("## Latency")
    out.append("")
    cold, repeat = latency_samples(qs)
    ttft_vals, ret_vals = ttft_samples(data)
    def row(name, vals):
        return [name, fmt_ms(percentile(vals, 50)), fmt_ms(percentile(vals, 95)), fmt_ms(max(vals)), len(vals)]
    rows = [row("Retrieval, first ask (pass 1)", cold)]
    if repeat:
        rows.append(row("Retrieval, repeated ask (passes 2+)", repeat))
    if ttft_vals is not None:
        rows.append(row("Time to first token", ttft_vals))
        rows.append(row("Retrieval part of TTFT flow", ret_vals))
    out += table(["Metric", "p50 (ms)", "p95 (ms)", "max (ms)", "samples"], rows)
    out.append("")
    # Per-pass view: the same 40 questions, repeated. Without a cache every pass does identical
    # work, so pass-to-pass differences come from the machine, not the code.
    lat_by_pass = [q.get("latencyMs") or [] for q in qs]
    n_pass = max((len(x) for x in lat_by_pass), default=0)
    ret = data.get("retrieval") or {}
    loads = ret.get("loadAveragePerPass") or []
    cache = {c["pass"]: c for c in ret.get("cachePerPass") or []}
    if n_pass:
        prow = []
        for p in range(n_pass):
            vals = [x[p] for x in lat_by_pass if len(x) > p]
            c = cache.get(p + 1)
            hit_rate = (f"{c['hits'] / (c['hits'] + c['misses']):.0%} ({c['hits']}/{c['hits'] + c['misses']})"
                        if c and (c["hits"] + c["misses"]) else "n/a")
            prow.append([p + 1, fmt_ms(percentile(vals, 50)), fmt_ms(percentile(vals, 95)),
                         f"{loads[p]:.2f}" if p < len(loads) else "n/a", hit_rate])
        out += table(["Pass", "p50 (ms)", "p95 (ms)", "load avg (1m) after pass", "cache hit rate"], prow)
        out.append("")
    start_load = (data.get("config") or {}).get("loadAverageAtStart")
    if start_load is not None:
        out.append(f"System load average (1 min) at start: {start_load:.2f}.")
        out.append("")
    prompt_chars = [x["promptChars"] for x in (data.get("ttft") or {}).get("samples", []) if "promptChars" in x]
    if prompt_chars:
        out.append(f"Prompt size in the TTFT flow: median {sorted(prompt_chars)[(len(prompt_chars) - 1) // 2]} chars, "
                   f"max {max(prompt_chars)} chars.")
        out.append("")
    ttft_meta = data.get("ttft") or {}
    if ttft_vals is not None:
        if ttft_meta.get("uniquePrefix"):
            out.append("TTFT prompts start with a unique nonce, so Ollama cannot reuse a cached prompt prefix: "
                       "every sample pays full prompt evaluation.")
        else:
            out.append("TTFT prompts were not made unique: Ollama may reuse the KV cache of a previous prompt "
                       "with the same prefix, so samples mix full and partial prompt evaluation.")
        out.append("")
    if ttft_vals is None:
        out.append("TTFT not measured: chat model unavailable.")
        out.append("")

    # Citations
    out.append("## Citations")
    out.append("")
    with_lines, total = citation_counts(qs)
    out.append(f"Citations with line ranges: {fmt_pct((with_lines, total))} ({with_lines}/{total})")
    out.append("")

    # Per-question
    out.append("## Per-question results")
    out.append("")
    rows = []
    for q in qs:
        top3 = ", ".join(f.replace("|", "\\|") for f in (q.get("retrievedFiles") or [])[:3]) or "(none)"
        rank = "null" if q.get("rank") is None else q["rank"]
        rows.append([q.get("id", ""), q.get("kind", ""), rank, top3])
    out += table(["id", "kind", "rank", "top-3 retrieved files"], rows)
    out.append("")

    return "\n".join(out)


def load(path):
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def main(argv):
    if len(argv) != 2:
        sys.exit("usage: python3 report.py <results.json>")
    print(render(load(argv[1])))


if __name__ == "__main__":
    main(sys.argv)
