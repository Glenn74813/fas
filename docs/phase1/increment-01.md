# Phase 1 · Increment 1: Foundation

**Date:** 2026-10-22 · **Scope:** I §6 weeks 1–4 (platform, audit, identity/RBAC, organization, configuration, numbering) plus the UI shell.
**Status:** built. Unit and web tests pass. **SQL Server integration tests are written but have not run** (no Docker on the build machine). **Not yet signed in against a real Entra ID tenant.** Nothing in this increment is `VERIFIED` in the register.

## 1. What was built

| Module | Delivered | Main TOR / register links |
|---|---|---|
| shared | RFC 9457 error model with stable codes, field violations and correlation ID · request/actor context · business clock (Asia/Manila) · `EffectivePeriod` · `AccessGuard` port | TOR 27.3.14, 4.4 · MP-17-02, MP-4.4-04/05 |
| audit | Append-only, **hash-chained** audit log written in the business transaction · denials recorded independently so they survive rollback · secret masking · search API (itself audited) · chain verification API · DB trigger blocks UPDATE/DELETE | TOR 27.4.3, 27.6.5 · MP-16.3-01/02/03 |
| identity | Entra ID OIDC sign-in in BFF mode (tokens never reach the browser) · server-side JDBC sessions · FAS users created on first sign-in **with no access** · disable user kills sessions · scoped role grants (org unit ± descendants, fund, effective period) · request → approve/reject → revoke · **SOD-01, SOD-08, SOD-10** checks in code **and** as DB CHECK constraints · one-time audited bootstrap of the first Security Administrator · CSRF (SPA pattern), strict CSP, 401 JSON for API calls | TOR 27.1.5–27.1.6, 27.2.6–27.2.7, 27.2.10 · MP-3.4-*, MP-15-04, MP-16.1-* |
| organization | Effective-dated org structure: stable unit codes, versioned name/type/parent, change from a date, close, structure **as of any date**, history, cycle prevention · unit types and the three TOR funds seeded | TOR 1.2–1.4, 2.1.2–2.1.4, 10.1.2–10.1.4, 11.2 · TOR-1.3, MP-5.3-17 (org part) |
| systemconfiguration | Configuration keys with typed values (string/integer/decimal/boolean/date/JSON) and scope (global/org unit/fund) · **maker-checker** proposals (SOD-06 in code and DB) · non-overlapping effective-dated timeline, no backdating of approved history · validator extension point · **official numbering**: series per scope (e.g. per fund) with yearly reset, format pattern = approved config, allocation inside the caller's transaction (**gap-free**), VOID keeps number and reason, DB triggers forbid delete and renumbering, sequence-continuity report | TOR 11.2, 26.3.3.1–26.3.3.4, IX (configurable for legal changes) · MP-2.1-04, MP-13.2-04/05 |
| frontend | React 19/TS/Vite/MUI shell, sign-in/out, permission-filtered navigation · screens: Home (my permissions), Organization structure (as-of date, create/change, history), Users and access (pending approvals, request access, users), Configuration (pending, settings, propose, history, define), Document numbering (series, create, continuity), Audit log (search, verify integrity) | MP §21 (partial) |

No PCSO policy values are seeded: no tax rates, allocation percentages, approval thresholds or number formats. The only seeds are reference terms that appear in the TOR (unit types, the Operating/Charity/Prize funds), permission codes, and **baseline role templates** (F §3, PROP; PCSO to confirm under CL-008).

## 2. Test evidence (executed 2026-10-22)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| ArchitectureTest (no float/double, controllers don't use repositories, no JdbcTemplate, no System.out) | 5 | pass |
| ModularityTest (Spring Modulith boundary verification) | 2 | pass |
| SecurityWebTest (401 vs redirect, CSRF, disabled user, Problem Details, no leaked internals, security headers, correlation ID) | 11 | pass |
| AuditChainTest (modify / delete / truncate detection) | 5 | pass |
| GrantPolicyTest (SOD-01/08/10) | 7 | pass |
| NumberFormatTest | 7 | pass |
| OrgHierarchyTest | 3 | pass |
| EffectivePeriodTest | 4 | pass |
| **Unit + web total** | **44** | **44 pass** |
| MigrationIT, AuditTrailIT, GrantWorkflowIT, OrgStructureIT, ConfigAndNumberingIT (SQL Server 2025 via Testcontainers) | 32 | **skipped: no Docker** |

```bash
cd frontend && npm test && npm run build
```

| Suite | Tests | Result |
|---|---|---|
| client.test.ts (CSRF header, Problem Details → ApiError, 401 → Entra sign-in, non-JSON errors) | 5 | pass |
| ui.test.tsx (permission-filtered nav, shell, org tree ordering) | 3 | pass |
| `tsc --noEmit` + production build | — | pass |

The integration tests are what prove the database-dependent behaviour:
- the migrations apply on SQL Server
- the triggers and CHECK constraints work
- 200 concurrent allocations produce exactly 1..200
- a rolled-back document doesn't consume its number
- SoD holds end to end, including the DB backstop
- branch-scoped access covers only descendants
- the effective-dated config timeline is respected

**Until they run, treat those behaviours as designed, not demonstrated.**

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Runtime | **Java 21 + Spring Boot 3.5.16** (project owner, 2026-10-22) | TOR 27.1.7 ("latest commercial versions") is still a conflict. Java 25 is the latest LTS. CL-004 stays open with PCSO. |
| Optimistic locking | JPA-managed `BIGINT row_version` instead of SQL Server `ROWVERSION` (D §1) | Simpler and portable with Hibernate. Same protection against lost updates. |
| Text columns | `NVARCHAR` everywhere | Avoids implicit-conversion index scans from Unicode JDBC parameters, and keeps names like "Peñafrancia" intact. |
| UUIDs in raw SQL | Bound and read as strings | Avoids depending on JDBC driver support for `java.util.UUID`. |
| Grant approval | Single-level maker-checker in identity for now | Moves onto the configurable workflow engine in the next increment. |
| Fiscal year in numbers | `{YYYY}`/`{YY}` use the calendar year of the business date | A fiscal-year token arrives with the fiscal calendar (CL-012). |
| Library versions | Pinned exact versions published at least 2 weeks earlier (npm `before=`) · Maven wrapper and distribution checksum-verified · JDK/Node SHA-256-verified | Supply-chain hygiene (MP §16, RK-SEC04). |

## 4. Known issues and gaps

1. **SQL Server integration tests not executed** (no Docker). Run `./mvnw verify` on a machine with Docker before this increment counts as verified.
2. **No Entra ID end-to-end test.** Sign-in, the `oid` claim mapping and the logout redirect need a test app registration (CL-007 / INT-01).
3. The application cannot run here without SQL Server and Entra, so **the UI has not been viewed in a browser**. Only component tests and the production build were checked.
4. **The SPA is not yet served by the backend.** In development the Vite proxy is used; packaging `frontend/dist` into the Spring Boot jar, plus deep-link fallback to `index.html`, is the next platform task.
5. No git repository exists in this folder, so there is no commit history yet. Initialize version control before further work.
6. Frontend bundle is 610 kB (186 kB gzip): one chunk. Code-split per module when more modules land.
7. The audit chain serializes all audit writes on one lock row. Measure under load (RK-T04); split per module if needed.
8. **Not in this increment:** workflow engine (multi-level, delegation, SLA, escalation), notifications (email/SMS), attachments with malware scanning, import pipeline, outbox/integration skeleton, OpenAPI-generated client, deployment DB-role scripts (INSERT/SELECT-only grants), and error/transaction log stores (TOR 27.4.4–27.4.5).

## 5. Security review (self-review, increment 1)

| Check | Result |
|---|---|
| Authentication only via Entra ID; no password path or bypass | ✔ by construction; not yet tested live |
| Server-side authorization on every service method; scoped grants never satisfy system-wide actions | ✔ unit-tested (policy); scope coverage in ITs (pending) |
| SoD enforced in code and in the database | ✔ code (unit); DB constraints in ITs (pending) |
| CSRF, CSP, frame-ancestors, nosniff, Referrer-Policy | ✔ SecurityWebTest |
| Errors leak no stack traces or internal messages | ✔ SecurityWebTest |
| Secrets in source | none; all via environment variables |
| Audit tamper evidence | ✔ verifier unit tests; DB trigger in ITs (pending) |
| Dependency vulnerabilities | npm audit: 0. Maven SCA (OWASP Dependency-Check / Trivy) not yet wired into the build |

## 6. Next increment (Phase 1, weeks 5–8)

1. Workflow engine (definitions, versions, routing by role/amount/fund/org, up to five levels, delegation, SoD at action time, SLA/escalation), with grant and config approvals moved onto it.
2. Notifications: in-app, plus email adapter and SMS adapter behind ports, with simulators.
3. Attachments with type/size/magic-byte validation, AV hook and SHA-256.
4. Import framework end to end (template → validation → preview → approval → commit → reconciliation).
5. Outbox and integration skeleton with the first simulator.
6. Serve the SPA from the backend, generate the TS client from OpenAPI, and add SCA to CI.
7. Run the SQL Server suite (needs Docker) and an Entra test-tenant sign-in.
