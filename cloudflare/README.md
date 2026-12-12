# Cloudflare demo deployment (Pages + Worker, no domain needed)

An online **demo** of the FAS local portal. It is not the production design: production runs on PCSO's
infrastructure with Entra ID sign-in and SQL Server Enterprise (see `docs/ops/installation-and-deployment.md`).

```
Browser ──► https://fas-demo.pages.dev   (Cloudflare Pages: the React frontend; open, no passcode)
               │  /api/*, /oauth2/*, /login, /dev-login   (Pages Functions, functions/_middleware.js)
               ▼
            fas-gateway   (Cloudflare Worker, service binding, no public URL of its own)
               │  BACKEND_ORIGIN = https://<random>.trycloudflare.com,  X-FAS-Gateway-Key
               ▼
            Cloudflare quick tunnel ──► this PC: the local portal on :8181 ──► its SQL Server demo database
```

**One database.** The site does not get a database of its own: it talks to the same local portal as
http://localhost:8181, the browser pane and the Playwright tests. A voucher entered on the site shows on :8181 and
the other way round. That database is the local portal's throw-away demo database: restarting the portal reloads
fresh demo data, for the site too.

Everything is free (`*.pages.dev`, Workers Free plan, quick tunnels). The trade-offs:

* The site works only while **this PC is on, the portal runs and `demo-backend.sh` has connected the tunnel**.
* A quick tunnel gets a **new address every time it starts**. Running `demo-backend.sh` again updates the Worker in
  seconds; the Pages address never changes.
* Quick tunnels are for testing (no uptime guarantee). A permanent address needs a domain on Cloudflare and a
  named tunnel.
* The demo sign-in lets anyone choose any demo user, administrators included, so the whole site is behind a
  **passcode** (the browser asks for a user name and password: any user name, the passcode as password). The
  tunnel address cannot be used to go around it: the portal refuses requests that come through Cloudflare without
  the gateway's key. All data is synthetic; never put real PCSO data in the local portal.
* One exception to the passcode: a buyer's e-invoice link (`GET /e-invoice/<token>` and its `/data.json`). Buyers
  have no passcode; the link's random token is the key, and it shows only that one document. The local portal
  prints these links and QR codes with this site's address (`LocalPortal.DEMO_SITE`; `FAS_PUBLIC_BASE_URL` overrides it).

## One-time setup

Prerequisites (already on this PC): the project toolchain (`.tools/`), Docker, `cloudflared`, frontend
dependencies (`cd frontend && npm ci`, which includes wrangler).

```bash
frontend/node_modules/.bin/wrangler login     # once: sign in to the Cloudflare account in the browser
cloudflare/deploy.sh                          # deploys the gateway Worker, creates and deploys the Pages site
cloudflare/demo-backend.sh                    # uses (or starts) the :8181 portal, opens the tunnel, points the Worker at it
```

Then open https://fas-demo.pages.dev. The site is open (no passcode) since 2026-12-11; `FAS_DEMO_PASSCODE=1 cloudflare/deploy.sh pages` puts the passcode back.

## Day to day

| Task | Command |
|---|---|
| Start the demo (after a reboot, or if the site says the backend is unreachable) | `cloudflare/demo-backend.sh` |
| Stop it (the tunnel, and the portal only if `demo-backend.sh` started it) | `cloudflare/stop-demo.sh` |
| Publish frontend changes | `cloudflare/deploy.sh pages` |
| Publish gateway changes | `cloudflare/deploy.sh gateway` |
| Backend changes | restart the :8181 portal (this resets its demo data), then `cloudflare/demo-backend.sh` |
| Put the passcode back / change it | (delete `.local/cloudflare-demo/site-passcode` to change it) `FAS_DEMO_PASSCODE=1 cloudflare/deploy.sh pages` |

State (gateway key, passcode, logs, PIDs) lives in `.local/cloudflare-demo/` (git-ignored). The portal reads the
gateway key from there on every request; set `FAS_DEMO_STATE_DIR` for both the scripts and the portal to move it.

## Settings

`demo-backend.sh` reads `DEMO_PORT` (8181), `FAS_DEMO_STATE_DIR` and `DEMO_SKIP_SECRET=1` (do not update the
Worker). The Pages project name is `name` in `pages/wrangler.toml`; change it there if `fas-demo` is taken.
