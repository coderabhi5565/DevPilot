#!/usr/bin/env bash
# One-command benchmark:  ./benchmarks/run.sh <label> [git-ref]   (ref defaults to HEAD)
#
# Builds the backend from a CLEAN git worktree of <git-ref>, so results always belong to an
# exact commit, never to uncommitted edits. Only the harness (RagBenchmarkTest.java) is copied
# in from the current tree, so old commits are measured with the same methodology.
# Then: fetch pinned repos, start Postgres (+ Redis if defined), flush Redis, index + evaluate
# via the real backend beans, and render benchmarks/results/<label>.{json,md,log}.
# AI provider/model and DB_URL come from the repo-root .env (see .env.example).
# REDIS_CONTAINER overrides the Redis container that is flushed (default devpilot-redis).
set -euo pipefail
LABEL="${1:?usage: benchmarks/run.sh <label> [git-ref] [extra -D flags]}"; shift
REF="${1:-HEAD}"; [ $# -gt 0 ] && shift
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SHA="$(git -C "$ROOT" rev-parse --short "$REF")"
WT="$ROOT/benchmarks/.worktrees/$LABEL"
RESULTS="$ROOT/benchmarks/results"
mkdir -p "$RESULTS"

"$ROOT/benchmarks/fetch_repos.sh"
if [ -z "${BENCH_SKIP_COMPOSE:-}" ]; then   # set when DB_URL/Redis point at other containers
  docker compose -f "$ROOT/docker-compose.yml" up -d --wait
fi
REDIS_CONTAINER="${REDIS_CONTAINER:-devpilot-redis}"
if docker ps --format '{{.Names}}' | grep -qx "$REDIS_CONTAINER"; then
  docker exec "$REDIS_CONTAINER" redis-cli FLUSHALL > /dev/null   # measure from a cold cache
fi

git -C "$ROOT" worktree remove --force "$WT" 2>/dev/null || true
rm -rf "$WT"; git -C "$ROOT" worktree prune   # leftovers from an interrupted run
git -C "$ROOT" worktree add --detach --quiet "$WT" "$SHA"
trap 'git -C "$ROOT" worktree remove --force "$WT" 2>/dev/null || true' EXIT
mkdir -p "$WT/backend/src/test/java/devPilot/backend/bench"
cp "$ROOT/backend/src/test/java/devPilot/backend/bench/RagBenchmarkTest.java" \
   "$WT/backend/src/test/java/devPilot/backend/bench/"
[ -f "$ROOT/.env" ] && cp "$ROOT/.env" "$WT/.env"

rm -f "$RESULTS/$LABEL.json" "$RESULTS/$LABEL.md"
echo "benchmarking $SHA ($REF) as '$LABEL'"
(cd "$WT/backend" && ./mvnw -q test \
  -Dtest=RagBenchmarkTest -Dgroups=benchmark -DexcludedGroups=none \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dbench.root="$ROOT/benchmarks" -Dbench.label="$LABEL" -Dbench.gitSha="$SHA" "$@") \
  > "$RESULTS/$LABEL.log" 2>&1 || true
grep '\[bench\]' "$RESULTS/$LABEL.log" || true

test -f "$RESULTS/$LABEL.json" || { echo "benchmark failed, see benchmarks/results/$LABEL.log"; exit 1; }
python3 -I "$ROOT/benchmarks/report.py" "$RESULTS/$LABEL.json" > "$RESULTS/$LABEL.md"
echo "wrote benchmarks/results/$LABEL.md"
