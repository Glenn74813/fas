# J. Acceptance Test Strategy

## 1. Evidence principle

A requirement row in B moves to **VERIFIED** only when there is evidence a third party can re-run or inspect:

| Evidence type | Produced by | Stored in |
|---|---|---|
| Automated test results tagged with the requirement ID | CI (JUnit `@Tag("MP-x.y-nn")`, Playwright tags) | CI artifacts, retained per release; summarized in the register coverage report |
| Golden-dataset reconciliation | Financial acceptance suite | Signed workbook: expected values prepared **independently by PCSO Accounting** vs system output |
| Security test results | SAST/SCA/DAST in CI + independent VAPT | Reports; findings tracker |
| UAT script execution | PCSO testers | UAT tool/workbook with tester, date, result, screenshots, defect IDs |
| Design or decision record | Review | `docs/decisions/` (ADR) for PROP rows |
| External validation | Partner test (BIR, bank…) | Partner acknowledgment + test log |

**Nothing is claimed as passing unless it was executed.** Test reports are attached to each phase gate exactly as produced.

## 2. Per-requirement definition of done (MP §2.2)

For every MAND/DER row, the checklist below must hold before VERIFIED:

1. Business rules implemented in the domain layer, with unit tests.
2. Persisted, with migration and constraints; integration test on SQL Server (Testcontainers).
3. API exposed and documented in OpenAPI; API test, including validation errors (Problem Details).
4. Permissions enforced; negative authorization test.
5. Workflow and SoD applied where relevant; SoD test.
6. Audit event written; test asserts the audit record.
7. Error handling and rollback; failure-injection test for financial operations.
8. UI screen with validation feedback; E2E test for the main path.
9. UAT script written and executed.

## 3. Test levels

| Level | Tooling | Scope / gate |
|---|---|---|
| Unit | JUnit 5, AssertJ, jqwik (property-based) for money/rounding/allocation | Domain rules: double entry, tax, FX, cost allocation, revenue allocation, budget availability, FIFO/WAC, depreciation, impairment, check sufficiency, numbering, routing, aging, payment allocation, reconciliation matching, duplicate detection. Mutation testing (PIT) on the accounting core (PROP) |
| Architecture | ArchUnit, Spring Modulith | No cycles, layering, no float/double in domain, no string-built SQL |
| Integration | Testcontainers (official SQL Server image), Spring Boot tests | Persistence, migrations (clean + upgrade from previous release), module-to-module posting, rollback, batch restart, outbox delivery, simulators |
| API | REST Assured, contract tests against OpenAPI | Every endpoint: authz, validation, idempotency, pagination |
| E2E | Playwright (Chromium, Firefox, WebKit; Edge/Opera via Chromium channels; real Safari on macOS runner, per compatibility test plan) | Key workflows per module; accessibility (axe) |
| Security | Semgrep/SpotBugs+FindSecBugs (SAST), OWASP Dependency-Check/Trivy (SCA), OWASP ZAP (DAST), custom authz suites | Unauthorized access, privilege escalation, cross-branch access, SoD, injection, XSS, XXE, uploads, token/session expiry, audit integrity, data exposure, rate limits |
| Performance | Gatling or k6 | Against PCSO-approved targets only (CL-038); load, stress, endurance, failover |
| Recovery | Scripted drills | Restore DB + documents + audit + queues; balances re-verified |
| Independent | Qualified third-party assessor | VAPT on the production candidate (MP §23) |

## 4. Financial acceptance suite (MP §22.4)

Each invariant is an automated test **and** a production-runnable check (G §3 LedgerIntegrityJob):

| ID | Invariant | Method |
|---|---|---|
| FAT-01 | Every posted journal balances (overall and per fund) | SQL assertion over all journals; property-based generation of random postings |
| FAT-02 | Subledger totals = control accounts | Per subledger reconciliation queries, after a scripted month of activity |
| FAT-03 | Duplicate import cannot double post | Re-submit identical file, renamed file, overlapping batch, concurrent submission |
| FAT-04 | Reversal keeps the original reference | Reverse and check links both ways; posted original unchanged (hash compare) |
| FAT-05 | Closed periods reject unauthorized posting | Every posting path (manual, import, subledger, API, scheduled) against soft and hard closed periods |
| FAT-06 | Disbursement cannot exceed available funds | Concurrent check issuance racing on the same bank/fund balance |
| FAT-07 | Budget controls per configured mode | Hard: block; soft: warn and override recorded; stage transfers do not double count |
| FAT-08 | Inventory valuation = GL | FIFO and WAC scenario sets with returns, transfers and adjustments |
| FAT-09 | Revenue allocation = source sales | Allocation totals per game/date/area/fund = imported sales; historical rate versions honoured |
| FAT-10 | Bank recon surfaces unmatched items | Seeded statement with known exceptions; nothing force-matched |
| FAT-11 | Cancelled/voided documents keep history | Number continuity report shows voids with reasons; no reuse |
| FAT-12 | Restored backup reproduces balances | Restore drill: TB hash, subledger totals and document counts compared to pre-backup snapshot |

**Golden datasets:** synthetic but realistic data covering each fund, area, game, branch and document type, labelled `SYNTHETIC TEST DATA`. PCSO Accounting prepares the expected results independently (spreadsheet), and the system output must match to the centavo. No production personal or financial data is used without written authorization and safeguards (MP §22).

## 5. UAT

- UAT scripts derived from register rows and PCSO business scenarios (month-end close, payroll-related disbursement if in scope, draw-day sales and allocation, branch collection day, procurement-to-pay, asset acquisition-to-disposal, billing-to-collection).
- Entry criteria: functional completion; no open critical defects; migration rehearsal data loaded in UAT; testers trained.
- Exit criteria: all scripts executed; no open critical or high defects (or approved workaround); sign-off by each process owner.
- Defect severity scale and SLAs agreed in Phase 1.

## 6. Production acceptance (MP §29)

A checklist of the 17 Definition-of-Done conditions, each mapped to its evidence above. Production acceptance is a formal PCSO sign-off. Nothing is claimed beyond the evidence collected: no compliance certification (e.g., BIR accreditation) is claimed unless the issuing authority has actually issued it.
