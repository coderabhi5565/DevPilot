#!/usr/bin/env bash
# Shallow-clones the pinned benchmark repos into benchmarks/.repos (gitignored).
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p .repos
grep -vE '^\s*(#|$)' repos.txt | while read -r full tag; do
  dir=".repos/${full##*/}"
  if [ ! -d "$dir" ]; then
    git -c advice.detachedHead=false clone -q --depth 1 --branch "$tag" "https://github.com/$full.git" "$dir"
  fi
  echo "$full@$tag $(git -C "$dir" rev-parse HEAD) tracked_files=$(git -C "$dir" ls-files | wc -l | tr -d ' ')"
done
