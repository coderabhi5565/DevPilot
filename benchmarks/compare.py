#!/usr/bin/env python3
"""Compare two or more benchmark results JSON files as a Markdown table.

Usage: python3 compare.py <before.json> <after.json> [more.json ...]
"""
import os
import sys

# Make report.py importable even under `python3 -I`, which drops the script's
# directory from sys.path.
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from report import fmt_ms, fmt_pct, fmt_rate, load, summarize  # noqa: E402


def fmt_int(v):
    return "n/a" if v is None else str(v)


ROWS = [
    ("Files indexed", "files", fmt_int),
    ("Chunks", "chunks", fmt_int),
    ("Hit@1", "hit1", fmt_rate),
    ("Hit@5", "hit5", fmt_rate),
    ("MRR", "mrr", fmt_rate),
    ("Hit@5 conceptual", "hit5_conceptual", fmt_rate),
    ("Hit@5 identifier", "hit5_identifier", fmt_rate),
    ("Retrieval p50 first ask (ms)", "cold_p50", fmt_ms),
    ("Retrieval p95 first ask (ms)", "cold_p95", fmt_ms),
    ("Retrieval p50 repeated ask (ms)", "repeat_p50", fmt_ms),
    ("Retrieval p95 repeated ask (ms)", "repeat_p95", fmt_ms),
    ("TTFT p50 (ms)", "ttft_p50", fmt_ms),
    ("TTFT p95 (ms)", "ttft_p95", fmt_ms),
    ("Citation line coverage", "citations", fmt_pct),
]


def main(argv):
    if len(argv) < 3:
        sys.exit("usage: python3 compare.py <before.json> <after.json> [more.json ...]")
    paths = argv[1:]
    datasets = [load(p) for p in paths]
    summaries = [summarize(d) for d in datasets]
    headers = [d.get("label") or os.path.basename(p) for d, p in zip(datasets, paths)]

    lines = ["| " + " | ".join(["Metric"] + headers) + " |",
             "|" + "---|" * (len(headers) + 1)]
    for name, key, fmt in ROWS:
        cells = [fmt(s[key]) for s in summaries]
        lines.append("| " + " | ".join([name] + cells) + " |")
    print("\n".join(lines))


if __name__ == "__main__":
    main(sys.argv)
