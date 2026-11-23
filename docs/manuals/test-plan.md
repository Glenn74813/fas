# Test plan and evidence (MP 23-28)

How the PCSO FAS is tested, what each level covers, how to run it, and where the evidence is. It puts the
[acceptance test strategy](../phase0/J-acceptance-test-strategy.md) into practice. The rule throughout is that
nothing is reported as passing unless it was run. Each increment's notes in `docs/phase1/` give that increment's
results exactly as produced.

## 1. Test levels

| Level | What it proves | Tool | Where | Count (2026-10-29) |
|---|---|---|---|---|
| Unit and web | business rules, calculations, input validation, permission refusals at the API, error responses | JUnit 5, Spring MockMvc | `backend/src/test/java`, classes `*Test` | 173 |
| Architecture and wiring | module boundaries; no floating point for money; no logic in controllers; no string-built SQL; the whole application context starts; secure defaults | Spring Modulith, ArchUnit, `ApplicationWiringTest`, `SecureConfigurationTest` | the same | included above |
| Integration on SQL Server | queries, constraints, transactions and rollback, posting, workflow, numbering, audit, jobs, on the mandatory database engine (never a substitute) | Testcontainers with SQL Server 2025 | classes `*IT` (53 classes) | 227 |
| Documentation checks | the data dictionary, ERDs, catalogues, UML and API description match the code | `SchemaDocsIT`, `UmlDocsTest`, `OpenApiSpecIT` | the same | included above |
| Front end | screen logic, formatting, the API contract (every call the UI makes exists in the API) | Vitest, Testing Library | `frontend/src/**/*.test.ts(x)` | 87 |
| End to end | the main paths through the real screens and server, by role: sign-in and sign-out, the menu against server refusals, maker-checker, journals, payments, checks, budget, inventory, property, billing, reports, the accessibility sweep over every page and tab; no page errors or security-policy violations allowed | Playwright (Chromium) | `frontend/e2e` (28 files) | 44 |
| Load | posting and reporting throughput on SQL Server | `LoadIT` | backend | 1 (in the integration count) |
| Dependencies | no known vulnerability in any Maven or npm dependency without a reasoned, dated waiver | `scripts/sca.py` (OSV) | repository root | every release |
| Security probes | no unauthenticated API (534 operations), no SQL injection (7 payloads against every filter, sort and ad hoc field) | scripted probes | increment 45 notes | run 2026-10-28 |

## 2. Traceability

Every backend test class carries `@Tag("MP-x.y-nn")` with the requirements it proves; 192 requirement IDs are
tagged. The [requirements register](../phase0/B-requirements-register.csv) cites the test classes in its
`test_ids` and `evidence` columns, and `docs/phase0/tools/inventory.py` checks that every cited test exists.
The per-module comparison with the TOR is in [system-inventory.md](../phase1/system-inventory.md).

## 3. Running the tests

| Suite | Command | Needs |
|---|---|---|
| Unit, web, architecture | `cd backend && ./mvnw test` | JDK 21 (`source .tools/env.sh`) |
| Everything on the back end | `cd backend && ./mvnw verify` | Docker (SQL Server container) |
| One integration test | `./mvnw verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=JournalIT` | Docker |
| Front end | `cd frontend && npm test && npm run typecheck` | Node 22 |
| End to end | `cd frontend && PLAYWRIGHT_BROWSERS_PATH=../.tools/ms-playwright npm run e2e` | the local portal on :8181 (started if not running), Docker |
| Dependencies | `python3 scripts/sca.py` | internet access to osv.dev |

The results are written to `backend/target/surefire-reports` (unit), `backend/target/failsafe-reports`
(integration) and `frontend/playwright-report` (end to end, with a trace and screenshots of any failure).

## 4. Test data

Only synthetic data. The integration tests create their own records, with far-future fiscal years so that they
never collide. The browser tests run on the local demo portal (`backend/src/test/java/localportal/DemoData.java`),
which loads the real COA chart of accounts and invented suppliers, agents, customers and documents. No PCSO
production data is used or needed.

## 5. Entry and exit criteria

| Stage | Entry | Exit |
|---|---|---|
| A change | — | `./mvnw verify`, `npm test`, typecheck and the affected browser tests pass; the generated documents are regenerated |
| A release candidate | all changes merged | the full back-end build, the front-end tests, the **full** browser suite and the dependency check pass with no unwaived finding; release notes written |
| Functional acceptance (UAT) | release candidate installed in PCSO's test environment with the settings PCSO approved; UAT scripts agreed | every UAT script executed by PCSO testers with result and evidence; no open critical or high defect |
| Financial acceptance | golden datasets prepared **independently by PCSO Accounting** | system output equals the expected values (the signed workbook of the strategy, §1) |
| Security acceptance | release candidate in the test environment | the independent vulnerability assessment and penetration test report no open critical or high finding |
| Production | all of the above, PCSO's written acceptance | the deployment plan of the installation guide, with a restore test before go-live |

## 6. What is outside this plan, and who does it

- **UAT scripts and their execution** (MP 23-29) belong to PCSO's testers. The user manual's tasks and the
  [use cases](../technical/uml/use-cases.md) are the starting point for writing them.
- **The vulnerability assessment and penetration test** (MP 23-30, 23-31) are done by independent testers.
- **The data migration reconciliation** (MP 23-36) is run at each migration rehearsal and at cutover.
- **Partner tests** (BIR EIS, banks, gateways) wait on each partner's test environment; see the
  [integration matrix](../technical/integration-matrix.md).

## 7. Defects

A defect found in any stage is logged with:
- the steps, the expected and actual result, and the evidence;
- its severity, which decides the response time in the SLA (TOR 30.5);
- the release that fixes it.

A fix is accepted only with a test that failed before the fix and passes after it. Known issues that remain at a
release are listed in its [release notes](release-notes.md).
