#!/usr/bin/env bash
# Waits until the store answers its health check: wait-store.sh <url> [seconds]; and, with WITH_EXPLAINER, until the store
# says there that its explainer answers it (a little slower to start; records are made and read all the same).
set -euo pipefail
url="${1:?wait-store.sh <url> [seconds]}"; limit="${2:-120}"
health="$(mktemp)"; trap 'rm -f "$health"' EXIT
answers() { [ "$(curl -s -o "$health" -w '%{http_code}' --max-time 3 "$url/health" 2>/dev/null)" = 200 ]; }
explains() { answers && grep -q '"explainer":"ok"' "$health"; }
wait_for() { for _ in $(seq 1 "$limit"); do "$1" && return 0; sleep 1; done; return 1; }
wait_for answers || { echo "store: no answer at $url/health after ${limit}s (make docker.logs)" >&2; exit 1; }
echo "store: answers at $url"
[ -n "${WITH_EXPLAINER:-}" ] || exit 0
wait_for explains || { echo "explainer: the store has no answer of it after ${limit}s (make docker.logs)" >&2; exit 1; }
echo "explainer: answers the store"
