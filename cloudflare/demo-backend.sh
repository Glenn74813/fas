#!/usr/bin/env bash
# Connects the FAS local portal on this PC (:8181) to the Cloudflare gateway Worker:
#   1. uses the local portal that is already running on :8181 (same backend, same database, same demo data as
#      the browser pane and Playwright: no separate database); if none is running, starts it exactly as
#      .claude/launch.json does and waits until its demo data is loaded,
#   2. opens a Cloudflare quick tunnel (https://<random>.trycloudflare.com) to it,
#   3. stores the tunnel address and the gateway key in the gateway Worker's secrets (needs `wrangler login`).
# A quick tunnel gets a new address every time it starts, so re-run this script after a restart; step 3 updates
# the Worker immediately and the Pages address never changes.
# Stop with ./stop-demo.sh: it stops the tunnel, and the portal only if this script started it.
set -Eeuo pipefail

CF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$CF_DIR/.." && pwd)"
STATE="${FAS_DEMO_STATE_DIR:-$ROOT_DIR/.local/cloudflare-demo}"   # git-ignored; the portal reads gateway-key from here
PORT="${DEMO_PORT:-8181}"
WRANGLER="$ROOT_DIR/frontend/node_modules/.bin/wrangler"
PROJECT="$(sed -nE 's/^name *= *"([^"]+)".*/\1/p' "$CF_DIR/pages/wrangler.toml")"

log() { printf '[demo] %s\n' "$*" >&2; }
die() { log "$*"; exit 1; }

command -v cloudflared >/dev/null || die "cloudflared not found"
command -v curl >/dev/null || die "curl not found"
[[ -x "$WRANGLER" ]] || die "wrangler not found: run (cd frontend && npm ci)"
mkdir -p "$STATE"
chmod 700 "$STATE"

# ---------------------------------------------------------------- secrets (created once, kept)
secret() {   # secret <file> <generator>: reads the file, creating it on first use
  local f="$STATE/$1"
  if [[ ! -s "$f" ]]; then (umask 077; eval "$2" > "$f"); fi
  cat "$f"
}
GATEWAY_KEY="$(secret gateway-key 'openssl rand -hex 32')"
secret site-passcode 'printf "fas-%s" "$(openssl rand -hex 5)"' >/dev/null

# ---------------------------------------------------------------- local portal (:8181)
running() { [[ -s "$STATE/$1.pid" ]] && kill -0 "$(cat "$STATE/$1.pid")" 2>/dev/null; }
portal_up() { [[ "$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "http://localhost:$PORT/dev-login")" == 200 ]]; }

if portal_up; then
  log "using the local portal already running on :$PORT (its database and demo data are shared with the site)"
elif running portal; then
  log "local portal is starting (pid $(cat "$STATE/portal.pid")); waiting for it"
else
  if (exec 3<>"/dev/tcp/127.0.0.1/$PORT") 2>/dev/null; then die "port $PORT is in use by a program that is not the FAS local portal"; fi
  [[ -f "$ROOT_DIR/.tools/env.sh" ]] || die "toolchain not found: $ROOT_DIR/.tools/env.sh"
  log "starting the local portal on :$PORT (log: $STATE/portal.log); the build and demo data take several minutes"
  : > "$STATE/portal.log"
  setsid bash -c "source '$ROOT_DIR/.tools/env.sh' && cd '$ROOT_DIR/frontend' && npm run build && cd ../backend && \
    ./mvnw -o -q -Pspa spring-boot:test-run -Dspring-boot.run.main-class=localportal.LocalPortal \
    -Dspring-boot.run.arguments=--server.port=$PORT" > "$STATE/portal.log" 2>&1 < /dev/null &
  echo $! > "$STATE/portal.pid"
fi
if running portal; then
  for i in $(seq 1 900); do
    grep -q 'Local portal ready' "$STATE/portal.log" 2>/dev/null && portal_up && break
    running portal || { tail -n 40 "$STATE/portal.log" >&2; rm -f "$STATE/portal.pid"; die "the local portal exited during startup"; }
    sleep 1
    [[ $i == 900 ]] && die "the local portal was not ready after 15 minutes (log: $STATE/portal.log)"
  done
fi
portal_up || die "the local portal on :$PORT does not answer"
log "local portal is up"

# ---------------------------------------------------------------- quick tunnel
if running tunnel && [[ -s "$STATE/tunnel.url" ]]; then
  TUNNEL_URL="$(cat "$STATE/tunnel.url")"
  log "tunnel already running: $TUNNEL_URL"
else
  : > "$STATE/tunnel.log"; rm -f "$STATE/tunnel.url"
  setsid cloudflared tunnel --no-autoupdate --url "http://localhost:$PORT" > "$STATE/tunnel.log" 2>&1 < /dev/null &
  echo $! > "$STATE/tunnel.pid"
  TUNNEL_URL=""
  for _ in $(seq 1 60); do
    TUNNEL_URL="$(grep -oE 'https://[a-z0-9-]+\.trycloudflare\.com' "$STATE/tunnel.log" | head -n1 || true)"
    [[ -n "$TUNNEL_URL" ]] && break
    running tunnel || break
    sleep 1
  done
  [[ -n "$TUNNEL_URL" ]] || { tail -n 20 "$STATE/tunnel.log" >&2; die "the quick tunnel did not start"; }
  echo "$TUNNEL_URL" > "$STATE/tunnel.url"
  log "tunnel: $TUNNEL_URL"
fi

# ---------------------------------------------------------------- point the Worker at the tunnel
put_secret() {
  printf '%s' "$2" | (cd "$CF_DIR" && "$WRANGLER" secret put "$1" --config gateway/wrangler.jsonc) >>"$STATE/wrangler-secret.log" 2>&1
}
: > "$STATE/wrangler-secret.log"
if [[ "${DEMO_SKIP_SECRET:-}" == 1 ]]; then
  log "DEMO_SKIP_SECRET=1: not updating the Worker; set BACKEND_ORIGIN to $TUNNEL_URL yourself"
elif put_secret GATEWAY_KEY "$GATEWAY_KEY" && put_secret BACKEND_ORIGIN "$TUNNEL_URL"; then
  log "gateway Worker now forwards to the tunnel"
else
  tail -n 15 "$STATE/wrangler-secret.log" >&2
  die "could not update the Worker (run ./deploy.sh first, after 'wrangler login'), then re-run this script"
fi

cat >&2 <<EOF

  Site:      https://$PROJECT.pages.dev
  Passcode:  in $STATE/site-passcode (the browser asks for a user name and password: any user name, the passcode as password)
  Sign in:   choose a demo user; the data is the local portal's, shared with http://localhost:$PORT
  Stop:      $CF_DIR/stop-demo.sh

EOF
