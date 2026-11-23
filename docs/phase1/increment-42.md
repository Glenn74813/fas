# Increment 42: the remaining TOR software items

**Date:** 2026-10-27 · **Scope:** the TOR and master-prompt software items that were still open:
- role dashboards (MP 21-01);
- backup, restoration tests, recovery checks, key recovery and records retention (MP 19-01, 19-02, 19-04, 19-05, 19-06);
- a load test (MP 20-03);
- secure configuration (TOR 27.2.11);
- OAuth 2.0 for system clients (TOR 27.3.3);
- framework agreements (MP 12.2-05).

The IAR in COA layout with its print log was already built in increment 31.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-106. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Role dashboards | The home page shows **Your dashboard**: figures from each module the user's roles can read, grouped by menu section, each linking to its page:<br>• **Accounting:** journals waiting for approval, drafts, and journals posted this month.<br>• **Payables:** vouchers waiting for approval, and approved vouchers not yet paid.<br>• **Receivables and billing:** agents' receivables open, bills unpaid, and bills past due.<br>• **Supply and property:** items at their reorder point, stock value, property book value, and property for repair or unserviceable.<br>Modules add figures through the shared `DashboardFigure` interface. | MP 21-01 |
| Backups and restore tests | `backend/deploy/sql/backup/backup.sql` takes full, differential and log backups. Each is checksummed, AES-256 encrypted with a server certificate, compressed where the edition allows, and verified at once.<br>`restore-test.sql` restores a backup as a scratch copy, runs DBCC CHECKDB, compares the row count of every table with the live database, and drops the copy.<br>The runbook `docs/ops/backup-and-recovery.md` gives the proposed schedule, the off-site copy, the restore procedure, and configuration and key recovery. | MP 19-01, 19-02, 19-05 |
| Recovery checks | **Operations › Recovery checks** runs every module's consistency checks after a restore or an outage:<br>• posted journals balance;<br>• the ledger equals the entries;<br>• stock balances equal the stock cards;<br>• no outbound message is stuck or failed for good;<br>• no notice is stuck in sending;<br>• no retry-safe request was left open.<br>Each check gives examples and what to do. The checks also run every night, and what they find goes to the error log, which alerts. | MP 19-04 |
| Retention and legal holds | **Operations › Retention and legal holds.** The retention period is an approved setting of at least 10 years; until it is set, 10 applies.<br>• **Schedule:** journals, vouchers, bills and the audit trail by year, each with the year it is kept through and whether it may now be offloaded to archive storage.<br>• **Legal holds:** on one record or a whole kind of record, with the reason and authority, released only by someone other than the person who placed it. A held kind of record is never shown as eligible for offloading.<br>Nothing is deleted. | MP 19-06 |
| Load test | `LoadIT`: 16 clerks posted 25 journals each at the same time to the same accounts, while 4 users read the trial balance.<br>• All 400 postings succeeded, and the ledger equals the entries.<br>• On the build machine's test container: about 54 postings a second, posting latency p50 261 ms and p95 527 ms.<br>• The report is written to `target/load-report.md`.<br>Failover tests need PCSO's high-availability set-up (CL-038). | MP 20-03 |
| Secure configuration | The production defaults are tested:<br>• no stack traces or messages in errors;<br>• the session cookie is HttpOnly, Secure and SameSite;<br>• the content security policy allows this origin only;<br>• only `health` and `info` management endpoints are exposed;<br>• the API docs and Swagger UI are now **off** unless `FAS_API_DOCS=true`;<br>• proxy headers are ignored unless configured;<br>• no secret appears in the configuration.<br>The deployment checklist against the CIS benchmarks is in `docs/ops/secure-configuration.md`. | TOR 27.2.11 |
| OAuth 2.0 for systems | Besides API keys, a system client registered with its Entra service principal may call with an Entra access token from the client credentials grant. The token must be:<br>• signed by the tenant;<br>• for the FAS API audience (`FAS_API_AUDIENCE`);<br>• unexpired;<br>• app-only.<br>People's delegated tokens are refused; people use their browser sign-in. | TOR 27.3.3 |
| Framework agreements | **Procurement › Framework agreements.**<br>• **Recording:** an agreement awarded to a supplier has a reference, period, ceiling, and items with agreed prices and optional maximum quantities. It is approved by another person.<br>• **Call-offs:** while it is in force, approved request lines with the same item code and unit are called off at the agreed price without a canvass, then ordered as any award.<br>• **Limits:** call-offs never go past an item's maximum, the ceiling or the period.<br>• **Ending:** an agreement can be ended early with a reason. | MP 12.2-05 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 170 | pass |
| of which new: **SecureConfigurationTest**: secure production defaults, no secrets in configuration, content security policy. | 3 | pass |
| SQL Server ITs from increments 1–41 | 214 | pass |
| **DashboardIT** (new): each role sees its own figures, and every module's figures compute. | 1 | pass |
| **BackupRestoreIT** (new): encrypted full, differential and log backups; the restored copy is consistent and equal; a row written later is reported; bad input refused. | 1 | pass |
| **RecoveryAndRetentionIT** (new): every check runs; a request left open by a "crashed" node is found; the schedule by year; the 10-year minimum; holds and their release by another person. | 2 | pass |
| **ClientTokensIT** (new), over HTTP with a test-only signing key: an app token of a registered client is accepted; delegated, wrong-audience, expired, wrongly signed and unknown-client tokens are refused. | 1 | pass |
| **LoadIT** (new): 400 concurrent postings with readers. | 1 | pass |
| **ProcurementIT**, new test: a framework agreement with SoD approval; a call-off at the agreed price and the PO that follows; the item maximum, ceiling, item code and early ending all enforced. | 1 | pass |
| **Total** | **392** | **pass** |

The first full run had 15 errors in the property ITs. They came from the backup test, which left `SET NOCOUNT ON` on a pooled connection. The test now resets its session settings, and the full run passes.

Frontend: typecheck and 83 tests pass. The API contract covers 444 spec paths.

E2E: 43 tests, all passing. New:
- the AP clerk's and the property officer's dashboards differ;
- the system administrator runs the recovery checks and sees the retention schedule;
- the procurement officer records a framework agreement and submits it.

The accessibility sweep covers the new pages and tabs.

## 3. Migrations

- `V7_0__retention_legal_holds.sql`: `ops.legal_hold`, the setting key `ops.retention-years`, and the permissions `ops:retention:read` and `ops:retention:hold`.
- `V7_1__framework_agreements.sql`: the framework agreement, item and call-off tables, and the `PROC_FRAMEWORK` workflow.

## 4. What remains

No TOR software item is left unbuilt. What remains:
- **Waiting on PCSO** (clarification register): formats, file specifications, tax computations, the digital signature provider, workload figures and the HA set-up.
- **Project deliverables:** UML and manuals, the independent vulnerability assessment and penetration test, acceptance testing, training, rollout and warranty.
- **Sign-off:** every built row still needs PCSO's acceptance testing before it counts as `VERIFIED`.
