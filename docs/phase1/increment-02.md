# Phase 1 · Increment 2: Workflow, notifications, attachments, imports

**Date:** 2026-10-22 · **Scope:** I §6 weeks 5–7 (workflow engine, notifications, attachments, import framework). Access-grant and configuration approvals were moved onto the engine.
**Status:** built and tested. Unit, web and wiring tests pass (79). **Update, same day: all 50 SQL Server integration tests now pass on SQL Server 2025**, run twice (§6). Entra sign-in is still untested. No email has been sent through a real relay, no SMS provider is connected, and no real malware scanner has been tried. Nothing is `VERIFIED` in the register.

## 1. What was built

| Module | Delivered | Main TOR / register links |
|---|---|---|
| workflow (new) | **Definitions** with versions that have effective dates. A version takes effect only after a second person approves it (SOD-06), and running approvals keep the version they started with. **Steps:** 1–10 levels. Each level names the approver's permission, can apply only from a minimum amount or only for one fund, and can have SLA hours and an escalation permission. **Separation of duties is checked when someone acts:** the initiator can't approve (SOD-01), excluded people such as a grantee can't (SOD-08), and nobody acts on two levels (SOD-02). Delegates are held to the same rules. **Delegations** have dates and an optional document type, and can't be passed on. **Other actions:** reassign to one eligible person, return for correction, reject, withdraw. **Escalation job:** claims each overdue task once, safely across servers. **Outcome:** published inside the final approver's transaction, so the owning module can refuse it and roll the approval back. **Approvals page and workflow definition page** (TOR 27.5.10). | TOR 1.17, 1.18, 2.1.17, 8.1, 27.5.10 · MP-15-01…10 |
| identity | Grant approval now runs through the `IAM_ROLE_GRANT` workflow. The grantee is excluded from acting, and the conflicting-roles check (SOD-10) runs on final approval. If that check fails, the approval rolls back. Requests can be withdrawn. SMS mobile number, masked in every view. `UserDirectory` and `PermissionCatalog` interfaces for the lower modules. | MP-15-04, MP-5.2-03 |
| systemconfiguration | Configuration and number-format approvals now run through the `CFG_CHANGE` workflow. The timeline rules are re-checked on approval, and a conflict rolls it back. | MP-2.1-04 |
| notifications (new) | In-app notification center with an unread badge. Email through an SMTP adapter. SMS through a simulator, since no provider is contracted yet (CL-041). Email and SMS are queued in the business transaction, then delivered by a job that claims each message once, retries at 1 min / 5 min / 15 min / 1 h / 6 h, and then fails with an audited alert. Approvers are told about waiting and escalated tasks; people who can't act aren't notified. SMS stays off until PCSO approves the `notifications.sms.categories` setting. | TOR 8.1, 8.2, 22.2.3, 23.6 · MP-15-09 |
| documents (new) | Attachment pipeline:<br>• **Validation:** a size limit enforced while streaming, SHA-256, an extension allow-list matched against the file's actual bytes, and Office checks for real documents, zip bombs and macro projects.<br>• **Scanning:** malware scan through the ClamAV `clamd` protocol, or a simulator. Uploads are refused when no scanner is configured.<br>• **Storage:** content-addressed and write-once, with the hash re-checked on every read.<br>• **Downloads:** authorized by the owning module's policy (denied by default), always served as a download with `nosniff`, and audited. | TOR 12.3, 22.4.5, 24.1.6, 24.4 · MP-12.3-01/02 |
| imports (new) | The MP §18 pipeline:<br>• **Templates:** CSV and Excel (with an instructions sheet).<br>• **Validation:** CSV/Excel parsing (BOM, quotes; Excel dates and formulas); header, required, type, length and reference checks; duplicates within the file and against committed data; declared row count and control total.<br>• **Review:** row-by-row preview and an error-report CSV with spreadsheet-formula neutralization.<br>• **Approval and commit:** the same file can't be submitted twice; approval runs through the `IMPORT_<TYPE>` workflow, and the commit is all-or-nothing in the approver's transaction, reconciled by a database constraint.<br>• **History:** a full upload history.<br>**First import type: org units**, including parents created earlier in the same file. It's the loading path for the 83 sites in TOR 29.6. | TOR 1.19, 4.8, 7.8, 9.2, 9.3, 27.5.7–27.5.9 · MP-18-01…09 |
| frontend | New pages: Approvals (waiting for me, my submissions, history), Notifications plus the app-bar bell, Approval workflows (versions, steps, step editor, approve/reject), Delegations, Imports (upload, templates, history, row preview, error report, submit/discard). Access and Configuration now show pending items and point to Approvals. SMS number dialog. | MP §21 |

**Seeded baseline:** the three workflow definitions (`IAM_ROLE_GRANT`, `CFG_CHANGE`, `IMPORT_ORG_UNITS`) each have **one** approval step. That reproduces the maker-checker the TOR requires. **No amount thresholds, extra levels, SLAs or SMS categories are assumed.** PCSO enters them through the workflow definition page or configuration, under approval (CL-016, CL-041).

## 2. Test evidence (run on 2026-10-22)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Increment 1 unit/web/architecture/modularity suites | 44 | pass |
| WorkflowRulesTest (amount/fund routing, SOD-01/02/08, delegation including attempts to lend an ineligible person's authority, assignment) | 12 | pass |
| AttachmentPipelineTest (allow-list, content mismatch, EICAR, size, empty, fake/macro Office files, no scanner, name sanitizing, deduplication) | 9 | pass |
| ImportPipelineTest (validation steps, duplicates, control figures, row cap, CSV/XLSX readers, formula neutralization) | 10 | pass |
| BackoffTest (retry schedule, notification states) | 3 | pass |
| **ApplicationWiringTest** (whole application context against SQL Server dialect, no connection) | 1 | pass |
| **Total without Docker** | **79** | **79 pass** |
| SQL Server integration tests: increment-1 suites (rewritten for workflow approvals), plus WorkflowIT, OrgUnitImportIT, NotificationDispatchIT | 50 | **skipped: no Docker** |

```bash
cd frontend && npm test && npm run build
```

Frontend: 9 tests pass (including the upload helper and the notification badge), and the typecheck and production build succeed.

**What the wiring test caught.** `ApplicationWiringTest` is new. It boots the real context on the SQL Server dialect with JDBC metadata access off and a pool that never connects, so it checks bean wiring, entity mappings and every JPQL query without a database. It found three defects that would each have stopped the application at deployment:
- a constructor cycle between the import service and the attachment service
- a required list of message senders that is empty in production
- a startup transaction opened for nothing in the bootstrap check

It also showed that a library (Spring Session) enables scheduling by itself, so each job now checks the FAS switch.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Workflow engine | Purpose-built and table-driven (AD-03), not BPMN | As proposed in C §5 |
| Task assignment | Tasks go to a pool (permission + scope); who may act is decided at action time; optional reassignment to one person | Revoked grants or ended delegations take effect immediately |
| Delegation | **A delegate acts with the delegator's authority and doesn't need the same role**, with dates, document type, no onward delegation, separation of duties on both people, and both names recorded | **Changes F §5**, which said the delegate must already hold an equivalent role. PCSO to confirm its officer-in-charge practice (CL-016). |
| Outcome handling | Synchronous event inside the approver's transaction | Lets grants (SOD-10), configuration (timeline) and imports (duplicates) veto atomically |
| Notification channels | In-app always. Email if SMTP is configured. SMS only for approved categories | No email or SMS settings are pre-loaded |
| File storage | Local or mounted filesystem, content-addressed | Azure Blob / S3 adapter when hosting is decided (CL-007) |
| Malware scanner | ClamAV `clamd` adapter (one candidate) or simulator | The approved product is CL-042. With neither, uploads are refused. |
| Import size | All-or-nothing commit, 50,000-row cap per upload (configurable) | Chunked Spring Batch commit when a type needs larger files |
| SLA hours | Calendar hours | Business-day calendar later (CL-016) |

## 4. Known issues and gaps

1. ~~SQL Server integration tests not run.~~ Now run: 50/50 pass (§6).
2. **No real email relay, SMS provider or malware scanner tested.** Only simulators so far, which are refused unless `fas.integrations.allow-simulators=true`.
3. "My tasks" evaluates eligibility over all open tasks for each request. That's fine for current volumes and needs an index-backed query before going nationwide (RK-T04).
4. Notifications don't reach delegates of task holders yet (delegates do see the task in Approvals).
5. Digital signatures on approvals (TOR 27.5.11) are not integrated yet (CL-039).
6. The UI still hasn't been viewed in a browser (no SQL Server or Entra here). It is covered by component tests and the production build only.
7. Orphaned stored files: a file stored and then rolled back (e.g. a duplicate upload) leaves its bytes in the content-addressed store with no record. Needs a sweep job.
8. Carried over from increment 1: no git repository, the SPA isn't served by the backend yet, OpenAPI client generation, and Maven SCA in the build.

## 5. Security review (self-review)

| Check | Result |
|---|---|
| Approvals can't be bypassed: no direct approve endpoints remain for grants or configuration | ✔ by construction; IT pending |
| Separation of duties at action time, including delegates; one level per person | ✔ unit-tested; IT pending |
| Uploads: allow-list plus content check, zip-bomb and macro checks, malware scan, size limit, refused without a scanner | ✔ unit-tested |
| Downloads: deny by default, served as attachments only, `nosniff`, `no-store`, integrity-checked, audited | ✔ by construction |
| Error reports neutralize spreadsheet formula injection | ✔ unit-tested |
| Personal data: mobile numbers masked in views; notices contain no sensitive details | ✔ by construction |
| Simulators can't run unless explicitly allowed | ✔ conditional beans; production default `false` |

## 6. First run against SQL Server (2026-10-22)

Docker became available after the increment was written. The first full run passed 30 of 46 tests; one test class could not start its container. Every remaining failure was fixed:

| Failure | Cause | Fix | Kind |
|---|---|---|---|
| SHA-256 and currency columns unreadable ("conversion from char to NCHAR is unsupported") | `CHAR(n)` columns, while Hibernate reads all text as Unicode, which also breaks the project's own all-`NVARCHAR` rule | `NCHAR` in V1_5, V1_7, V1_8. **These migrations were edited in place**: no persistent database had ever applied them (only throwaway test containers). After this point, migrations are append-only. | **Product bug** |
| Queued email could wait indefinitely | `UPDATE TOP (n)` claims arbitrary rows, so under load a message can be skipped on every run | Claim oldest-due first through a CTE with `UPDLOCK, READPAST`, so parallel servers skip each other's rows | **Product bug** |
| Workflow tests refused with `wf:definition:read` | The test setup listed definitions without acting as any user | Setup acts as the workflow administrator | Test bug |
| No email rows in the notification tests | Test users had no email address | The fixture sets one | Test bug |
| Container start failures (`[AppLoader] Failed to load LSA: 0xc0070102`) | SQL Server itself aborts intermittently on this host's Linux 7.0 kernel, which Microsoft doesn't list as supported | One shared container per test run, 3 start attempts, 120 s startup timeout. Production needs a supported OS and kernel (RK-T08). | Environment |

Result, after the fixes:

| Run | Unit + web + wiring | SQL Server integration |
|---|---|---|
| `./mvnw verify` | 79/79 | **50/50** |
| Integration suite again (stability) | — | **50/50** in 45 s |

The behaviours that were designed but not yet demonstrated in §2 are now shown against a real database:
- migrations, triggers and CHECK constraints
- 200 concurrent allocations producing exactly 1..200 with no gaps
- rollback that doesn't consume a number
- tamper detection
- separation-of-duties backstops in the database
- org scope covering descendants
- the effective-dated timeline for configuration
- workflow levels, delegation, escalation and owner-module veto
- all-or-nothing imports with reconciliation
- email delivery and retries

**Register:** the affected rows stay `IN_PROGRESS`. Under J §2 a row is `VERIFIED` only after its end-to-end UI test and UAT script, and neither exists yet. Their evidence notes now say the integration tests pass.

## 7. Next (Phase 1 wrap-up, then Phase 2)

1. **Phase 1 completion:**
   - test sign-in against an Entra test tenant
   - add end-to-end UI tests (Playwright) so rows can move to `VERIFIED`
   - serve the SPA from the backend
   - initialize git, add SCA to the build, generate the OpenAPI client
   - outbox relay for integrations
2. **Phase 2 (core accounting, I §1):** chart of accounts (versions, segments, account rules), fiscal years with 15 or more periods, journal entry and posting engine (G §3), reversals, GL balances, trial balances, budget control. Journals and the chart of accounts will use the workflow and import framework built here.
