#!/usr/bin/env bash
# Stops what demo-backend.sh started, by PID (never by name): always the quick tunnel, and the local portal only
# if demo-backend.sh started it. A portal started elsewhere (the browser pane, Playwright) keeps running.
set -uo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STATE="${FAS_DEMO_STATE_DIR:-$ROOT_DIR/.local/cloudflare-demo}"
for name in tunnel portal; do
  f="$STATE/$name.pid"
  [[ -s "$f" ]] || continue
  pid="$(cat "$f")"
  if kill -0 "$pid" 2>/dev/null; then
    echo "[demo] stopping $name (pid $pid)"
    kill -TERM -- "-$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null
    for _ in $(seq 1 60); do kill -0 "$pid" 2>/dev/null || break; sleep 0.5; done
    kill -0 "$pid" 2>/dev/null && kill -KILL -- "-$pid" 2>/dev/null
  fi
  rm -f "$f"
done
rm -f "$STATE/tunnel.url"
echo "[demo] stopped; the site shows 'backend not reachable' until demo-backend.sh runs again"
