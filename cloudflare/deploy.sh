#!/usr/bin/env bash
# Publishes the FAS demo to Cloudflare: the gateway Worker, then the Pages site (frontend build + functions).
#   ./deploy.sh            both
#   ./deploy.sh gateway    the Worker only
#   ./deploy.sh pages      the site only (after frontend changes)
# Needs `wrangler login` once (frontend/node_modules/.bin/wrangler login). Creates the Pages project on first use
# and leaves the site open; FAS_DEMO_PASSCODE=1 ./deploy.sh pages sets the site passcode (.local/cloudflare-demo/site-passcode) again.
set -Eeuo pipefail

CF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$CF_DIR/.." && pwd)"
STATE="${FAS_DEMO_STATE_DIR:-$ROOT_DIR/.local/cloudflare-demo}"
WRANGLER="$ROOT_DIR/frontend/node_modules/.bin/wrangler"
PROJECT="$(sed -nE 's/^name *= *"([^"]+)".*/\1/p' "$CF_DIR/pages/wrangler.toml")"
WHAT="${1:-all}"

log() { printf '[deploy] %s\n' "$*" >&2; }
[[ -x "$WRANGLER" ]] || { log "wrangler not found: run (cd frontend && npm ci)"; exit 1; }
[[ -f "$ROOT_DIR/.tools/env.sh" ]] && source "$ROOT_DIR/.tools/env.sh"
mkdir -p "$STATE"; chmod 700 "$STATE"

if [[ "$WHAT" == all || "$WHAT" == gateway ]]; then
  log "deploying the gateway Worker"
  (cd "$CF_DIR" && "$WRANGLER" deploy --config gateway/wrangler.jsonc)
fi

if [[ "$WHAT" == all || "$WHAT" == pages ]]; then
  log "building the frontend"
  rm -rf "$CF_DIR/pages/dist"
  (cd "$ROOT_DIR/frontend" && npm run build -- --outDir "$CF_DIR/pages/dist" --emptyOutDir)
  cp "$CF_DIR/pages/static/_headers" "$CF_DIR/pages/dist/_headers"

  cd "$CF_DIR/pages"
  if ! "$WRANGLER" pages project list 2>/dev/null | grep -qE "[│|] *$PROJECT *[│|]"; then
    log "creating the Pages project $PROJECT"
    "$WRANGLER" pages project create "$PROJECT" --production-branch main
  fi
  # The site is open by default (the user removed the passcode on 2026-12-11). FAS_DEMO_PASSCODE=1 puts it back.
  if [[ "${FAS_DEMO_PASSCODE:-0}" == 1 ]]; then
    if [[ ! -s "$STATE/site-passcode" ]]; then
      (umask 077; printf 'fas-%s' "$(openssl rand -hex 5)" > "$STATE/site-passcode")
    fi
    log "setting the site passcode"
    tr -d '\n' < "$STATE/site-passcode" | "$WRANGLER" pages secret put DEMO_PASSCODE --project-name "$PROJECT" >/dev/null
  else
    log "no site passcode (open site)"
    "$WRANGLER" pages secret delete DEMO_PASSCODE --project-name "$PROJECT" >/dev/null 2>&1 <<< y || true
  fi
  log "deploying the site"
  "$WRANGLER" pages deploy --branch main --commit-dirty=true
fi
