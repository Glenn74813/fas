# PCSO Financial Accounting System (FAS)

Integrated financial accounting, cash, AP/AR, revenue allocation, budget, procurement, inventory, property and
e-invoicing platform for the Philippine Charity Sweepstakes Office. The requirements are the TOR (`docs/TOR.pdf`).
Traceability is in `docs/phase0/`.

| Part | Stack | Folder |
|---|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Modulith (modular monolith), JPA/Hibernate, Flyway, Spring Security (Entra ID OIDC) | `backend/` |
| Database | Microsoft SQL Server Enterprise (mandatory, TOR 27.1.3). Tests use SQL Server 2025 in Testcontainers | `backend/src/main/resources/db/migration` |
| Frontend | React 19, TypeScript, Vite, MUI, TanStack Query | `frontend/` |
| Design and traceability | Phase 0 package, TOR clause index, requirements register | `docs/` |
| Online demo | Cloudflare Pages + a gateway Worker, reaching the local portal on this PC through a quick tunnel (same demo database as :8181; see `cloudflare/README.md`) | `cloudflare/` |

**Status:** release 1.0 candidate for user acceptance. Every buildable TOR requirement is built; what remains
waits on PCSO or partners. See the [release notes](docs/manuals/release-notes.md), the
[manuals](docs/manuals/) and the increment notes in `docs/phase1/`.

## Toolchain

Everything is project-local in `.tools/` (gitignored); nothing is installed system-wide.

```bash
source .tools/env.sh
```

This puts Temurin JDK 21 and Node 22 on the `PATH`. Maven comes from the wrapper (`backend/mvnw`, pinned to
3.9.16 by SHA-512). SQL Server integration tests need Docker.

## Build and test

```bash
cd backend && ./mvnw verify
```

That runs the unit, web and architecture tests, plus the SQL Server integration tests (`*IT`). Without Docker the
integration tests are reported as **skipped**; they are never replaced by another database.

```bash
cd backend && ./mvnw test
```

That runs the unit and web tests only (no Docker needed).

```bash
cd frontend && npm ci && npm test && npm run build
```

`npm test` includes the API contract test: every `/api/v1` call in the UI must exist, with its method, in
`frontend/src/api/openapi.json`. That file is exported by the backend's `OpenApiSpecIT`, which fails when it is out of
date. After an API change, regenerate it and the endpoint list:

```bash
cd backend && ./mvnw verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=OpenApiSpecIT -Dfas.openapi.write=true
```

```bash
cd frontend && npm run gen:api
```

End-to-end tests (Playwright, Chromium) run against the whole application on one origin: the local demo portal on
:8181 (synthetic data, throw-away SQL Server container), which serves the SPA from the backend. If the portal is not
running they start it first. The tests add synthetic records to its demo data. They need Docker and the Playwright
browser once (`npx playwright install chromium-headless-shell`).

```bash
cd frontend && PLAYWRIGHT_BROWSERS_PATH=../.tools/ms-playwright npm run e2e
```

Dependency vulnerabilities (SCA): every Maven and npm dependency, direct and transitive, is checked against OSV
(osv.dev). The script fails on any finding not covered by a reasoned entry that has not expired in
`scripts/sca-allowlist.json`. Add `--runtime` to check only what ships. Run it before every release.

```bash
python3 scripts/sca.py
```

## Packaging

The `spa` profile copies the frontend build into the backend jar, so one server (one origin, no CORS) serves the API and
the SPA. Browser routes such as `/journals/123` are answered with `index.html`.

```bash
cd frontend && npm ci && npm run build
```

```bash
cd backend && ./mvnw -Pspa package
```

## Running locally

The backend needs a SQL Server database and a Microsoft Entra ID app registration. There is deliberately no
password login or development bypass (MP §3.4).

Environment variables (never commit their values):

| Variable | Purpose |
|---|---|
| `FAS_DB_URL` | e.g. `jdbc:sqlserver://localhost:1433;databaseName=fas;encrypt=true;trustServerCertificate=true` (trust only for local dev) |
| `FAS_DB_USERNAME` / `FAS_DB_PASSWORD` | Application login (INSERT/SELECT/limited UPDATE in production) |
| `FAS_DB_MIGRATION_USERNAME` / `FAS_DB_MIGRATION_PASSWORD` | Optional separate Flyway principal (defaults to the app login) |
| `FAS_ENTRA_TENANT_ID` / `FAS_ENTRA_CLIENT_ID` / `FAS_ENTRA_CLIENT_SECRET` | Entra app registration. Redirect URI `http://localhost:8080/login/oauth2/code/entra` (and `:5173` when using the Vite dev server) |
| `FAS_BOOTSTRAP_ADMIN_OID` | Entra object ID of the first Security Administrator. Used once on an empty system; remove afterwards |
| `FAS_COOKIE_SECURE` | `false` only for plain-HTTP local development |
| `FAS_ATTACHMENTS_CLAMD_HOST` / `_PORT` | Malware scanner (ClamAV `clamd`). **Uploads are refused until a scanner is configured** |
| `FAS_ATTACHMENT_STORAGE` | Directory for uploaded files (default `data/attachments`) |
| `SPRING_MAIL_HOST` (+ `_PORT`, `_USERNAME`, `_PASSWORD`) and `FAS_NOTIFICATIONS_EMAIL_FROM` | SMTP relay for email notifications; email is off unless both are set |
| `FAS_PUBLIC_BASE_URL` | Base URL used in email links |
| `FAS_INTEGRATIONS_WEBHOOKS_CHANNELS_<NAME>_URL` / `_SECRET` | An outbound webhook channel for the outbox (https only; the secret signs each message with HMAC-SHA256). Messages for channels without both are held |
| `FAS_ALLOW_SIMULATORS` | `true` only in dev/test: simulated email, SMS and malware scanner ("SIMULATOR – NOT VALIDATED") |

For local development without a scanner or relay, set `FAS_ALLOW_SIMULATORS=true`.

Start SQL Server (requires Docker):

```bash
docker run -d --name fas-sql -e ACCEPT_EULA=Y -e MSSQL_SA_PASSWORD="$FAS_DB_PASSWORD" -p 1433:1433 mcr.microsoft.com/mssql/server:2025-CU9-GDR1-ubuntu-24.04
```

Then create the `fas` database, and start the backend and frontend in two terminals:

```bash
cd backend && ./mvnw spring-boot:run
```

```bash
cd frontend && npm run dev
```

Open http://localhost:5173. The Vite dev server proxies `/api`, `/oauth2` and `/login` to the backend, so the browser
sees one origin. OpenAPI is at `/v3/api-docs` and `/swagger-ui.html` once signed in.

## First use

1. Set `FAS_BOOTSTRAP_ADMIN_OID` to your Entra object ID and start the backend once. You become Security
   Administrator, and the grant is audited as a CRITICAL event. Remove the variable afterwards.
2. Every other grant follows request → approval by a different person (SOD-01, SOD-08). Toxic role pairs are refused
   (SOD-10; seeded: Configuration Maker vs Approver).
3. PCSO rules (tax rates, thresholds, numbering formats) are entered as configuration and approved by a second
   person. None are pre-loaded.
