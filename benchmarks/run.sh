#!/usr/bin/env bash
# One-command benchmark: ./benchmarks/run.sh <label>
# Fetches pinned repos, starts Postgres, indexes + evaluates through the real backend
# beans (RagBenchmarkTest), then renders benchmarks/results/<label>.{json,md}.
# AI provider/model come from the repo-root .env (see .env.example).
set -euo pipefail
LABEL="${1:?usage: benchmarks/run.sh <label> [extra -D flags]}"; shift || true
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

"$ROOT/benchmarks/fetch_repos.sh"
docker compose -f "$ROOT/docker-compose.yml" up -d --wait

cd "$ROOT/backend"
./mvnw -q test \
  -Dtest=RagBenchmarkTest -Dgroups=benchmark -DexcludedGroups=none \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dbench.root="$ROOT/benchmarks" -Dbench.label="$LABEL" \
  -Dbench.gitSha="$(git -C "$ROOT" rev-parse --short HEAD)" "$@" \
  | tee "$ROOT/benchmarks/results/$LABEL.log" | grep '\[bench\]' || true

test -f "$ROOT/benchmarks/results/$LABEL.json" || { echo "benchmark failed, see results/$LABEL.log"; exit 1; }
python3 -I "$ROOT/benchmarks/report.py" "$ROOT/benchmarks/results/$LABEL.json" > "$ROOT/benchmarks/results/$LABEL.md"
echo "wrote benchmarks/results/$LABEL.md"
