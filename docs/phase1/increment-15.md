# Phase 1 leftovers · Increment 15: Sign-in test, E2E, one-origin packaging, API contract, SCA, outbox

**Date:** 2026-10-23 · **Scope:** the platform items carried since Increment 1:
- an end-to-end test of Entra ID sign-in;
- Playwright end-to-end tests;
- serving the SPA from the backend;
- an OpenAPI-based client contract;
- software composition analysis (SCA);
- the transactional outbox relay for outbound integrations.

**Status:** built and tested (§2). Not available yet:
- **Sign-in against PCSO's tenant.** Entra ID sign-in is tested against a local stand-in for the identity provider. PCSO's tenant, MFA and a test app registration are still needed.
- **Browsers other than Chromium.** The other browsers in MP-3.2-05 need PCSO's supported-browser list.
- **Subscribed events.** No event leaves the FAS: nothing is subscribed, and each receiving system needs an interface agreement first.
- **Generated TypeScript types.** The UI's types stay hand-written. openapi-typescript needs TypeScript 5 and the project uses 7, so the contract test checks paths and methods instead.

All are listed in CL-080. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Entra ID sign-in | `EntraSignInIT` runs the real Spring Security sign-in against a local identity provider:<br>• the authorization request carries state, nonce and a **PKCE S256** challenge, and the token endpoint checks the verifier;<br>• the RS256 ID token is checked against the provider's keys, audience and nonce;<br>• the user is provisioned by object ID, the sign-in is audited, and the browser holds only an HttpOnly session cookie.<br>A forged token, a token without `oid` and a wrong state are refused.<br>**Fixed while testing:** PKCE was not sent (Spring adds it only for public clients, and the design requires it). A token without `oid` caused an unhandled error; it is now refused at sign-in. | TOR 27.2 · MP-3.4-01/02/05 |
| SPA from the backend | Maven profile `spa` copies `frontend/dist` into the jar. `SpaController` answers browser routes (up to three segments, no file extension) with `index.html`. The API, sign-in, actuator, OpenAPI, assets and files are never forwarded.<br>The production bundle has a single same-origin module script, so the CSP (`script-src 'self'`) holds. | C §3 (one origin, no CORS) |
| OpenAPI contract | springdoc documents `/api/**` only, with API information.<br>`OpenApiSpecIT` exports the spec to `frontend/src/api/openapi.json` and **fails when the copy is stale**. `npm run gen:api` generates `endpoints.ts` (paths and methods) from it.<br>`contract.test.ts` reads every `/api/v1` literal in the UI (template holes, conditional query strings, the method of each `api()` call) and checks it against the spec.<br>**Found:** the billing template's logo pointed at `/attachments/{id}` instead of `/attachments/{id}/content`; fixed. | MP-3.1-07, 3.2-03, 17-01 |
| SCA | `scripts/sca.py` lists every Maven dependency (`dependency:list`, direct and transitive) and every npm package in `package-lock.json`, queries OSV (osv.dev) and fails on any finding not covered by a reasoned, unexpired entry in `scripts/sca-allowlist.json`. `--runtime` limits it to what ships. A JSON report goes to `backend/target/sca-report.json`.<br>**First run:** 18 findings in shipped code (Tomcat, Jackson, log4j-api, commons-lang3, Spring MVC). Fixed by overriding Spring Boot's versions with patched releases at least two weeks old: Tomcat 10.1.61, Jackson 2.21.7, log4j 2.25.5, commons-lang3 3.21.0.<br>**Waived:** two Spring Framework 6.2 advisories have no open-source fix (XsltView, SSE view fragments). The FAS uses neither feature, a new architecture rule keeps it that way, and the waivers expire on 2027-01-31 (CL-080). `npm audit` also reports 0. | MP-23-32, TOR-27.7.8 |
| Outbox | New module `integration` (schema `intg`) with the published `OutboxApi.enqueue`:<br>• It must be called inside the producer's transaction (`MANDATORY`): the message is stored with the change or not at all. The same idempotency key returns the same message.<br>• Messages for a channel that is missing or incomplete are **held**, with the reason.<br>**Relay:** claims due messages with `UPDLOCK, READPAST`, so several nodes can relay at once; sends outside any transaction; takes back claims left by a crashed node.<br>• **Retry:** exponential backoff with ±20% jitter up to a limit, then **dead letter**, with an audit alert and a notice to integration administrators.<br>• **Circuit breaker:** a channel rests after repeated failures, without using up its messages' attempts.<br>• Every attempt is kept in `intg.integration_attempt`. | C AD-02, H "Adapter pattern" · MP-3.1-08, 17-06 |
| Webhook channel | `ChannelTransport` port with an HTTP adapter:<br>• POSTs the JSON envelope (`id`, `type`, `occurredAt`, `idempotencyKey`, `source`, `data`) with `Idempotency-Key`;<br>• signs `X-FAS-Signature: sha256=HMAC(secret, timestamp + "." + body)` with `X-FAS-Timestamp`;<br>• treats 2xx as delivered, retries 408/425/429/5xx and timeouts, and dead-letters other answers.<br>URLs and secrets come only from the environment (`FAS_INTEGRATIONS_WEBHOOKS_CHANNELS_<NAME>_URL`/`_SECRET`), must be https (plain HTTP only where simulators are allowed), and are never returned by the API. | MP-16.2-06, 17-09 |
| First producer | `intg.event-subscriptions` (approved, effective-dated setting, **not seeded**, validated before approval) sends `WORKFLOW_COMPLETED` for the document types and outcomes PCSO lists. The message carries IDs, type and outcome only, never names or comments (RA 10173). | MP-17-09 |
| UI | **Integrations** page: the outbox by status; each message's attempts, payload and SHA-256; release of held or dead messages with a reason; the channels with their circuit state. New role **INTEGRATION_ADMIN**, and auditors can read. | MP-17-06 |
| E2E | Playwright 1.64.0 (Chromium, `npm run e2e`). It builds the SPA, starts the demo portal with the SPA served by the backend on :8182, and waits for **readiness**, which comes only after the demo data is loaded. Tests:<br>• a deep link without a session, then sign-in;<br>• the CSP and nosniff headers, and an HttpOnly session cookie that scripts cannot read;<br>• the menu against server-side 403;<br>• sign-out ends the server session;<br>• a maker-checker change of a setting through the UI (the maker has no task; the checker approves; the history shows it approved);<br>• the Integrations page.<br>No CSP violations or page errors are allowed. | MP-3.1-10, 16.1-04 |
| Demo portal | User **Iris** (integration administrator). | — |

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring. New: SpaControllerTest 2, and the architecture rule against XsltView and SSE. | 138 | pass |
| SQL Server ITs from increments 1–14 | 126 | pass |
| **EntraSignInIT** (new): PKCE sign-in with provisioning, audit and an HttpOnly session; forged token; no `oid`; wrong state | 4 | pass |
| **OutboxIT** (new): see below | 7 | pass |
| **OpenApiSpecIT** (new): the exported spec is current and documents only `/api/v1` | 1 | pass |
| **Total** | **276** | **pass** |

**OutboxIT** covers:
- a subscribed approval is queued once, delivered once and signed, with no name or comment in the payload; a rolled-back transaction leaves no message;
- 503 and 429 are retried, then delivered, with three attempts kept;
- a 400 is dead-lettered with an alert and an audit record; release needs a reason and the admin permission;
- a missing channel and a missing secret are held, and the channels view never shows secrets;
- an unreachable channel gives up after the limit, and then its circuit rests without using attempts;
- enqueueing outside a transaction is refused, and the same key gives the same message;
- subscriptions are validated before approval.

Frontend: typecheck and 44 tests pass. New: 4 contract tests, covering 284 spec paths and every UI call.

E2E: `npm run e2e` runs 6 tests from a cold start (build, portal start, tests, stop): **6 pass**, 53 s.

SCA: `python3 scripts/sca.py` checked 176 Maven and 227 npm packages: 0 findings and 2 waived (exit 0).

**Found while testing:**
- PKCE was missing.
- A token without `oid` was an unhandled error.
- The billing logo URL was wrong.
- Five dependencies had known vulnerabilities.
- The portal's health endpoint reported UP before its demo data was loaded, so the first E2E run hit a 500 while the demo was still loading. The E2E now waits for readiness, and health probes are on in the test configuration as they are in production.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| TypeScript client | Hand-written client and types; spec-generated endpoint list and contract test | openapi-typescript needs TypeScript 5 (C §3 named orval or openapi-typescript) |
| Outbox mechanism | Own outbox table and relay, not Spring Modulith's event publication registry | Per-attempt records, holding, release and dead letters are needed (H) |
| Retry defaults | 10 attempts, 1 min doubling to 6 h, ±20% jitter; circuit rests 5 min after 5 failures; stale claims taken back after 10 min | Technical settings `fas.integrations.outbox.*`, CL-080 |
| Circuit breaker | Own per-node breaker | Resilience4j (H) not added for one use |
| Webhook format | FAS-defined envelope and signature, documented here | Not a partner's specification; each receiver needs an interface agreement (INT-19) |
| Spring 6.2 advisories | Waived until 2027-01-31, guarded by an architecture rule | Move to Spring Boot 4 / Spring Framework 7, CL-080 |

## 4. Migrations

`V4_6__integration_outbox.sql`:
- schema `intg`: `outbox_message` and `integration_attempt`;
- the permissions `intg:outbox:read` and `intg:outbox:admin`, and the role INTEGRATION_ADMIN (auditors can read);
- the setting `intg.event-subscriptions`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Before UAT, PCSO to supply:
   - a test app registration in its tenant, to test sign-in with MFA;
   - the supported browsers, to extend the E2E matrix;
   - interface agreements for the systems that should receive events.
2. Plan the move to Spring Boot 4 / Spring Framework 7 before the SCA waivers expire.
3. Business leftovers:
   - billing credit and debit notes, e-mail delivery, payment gateways, and linking collections to the cash module (CL-079);
   - property barcodes, counts and impairment;
   - late-delivery penalties and debit memos.
