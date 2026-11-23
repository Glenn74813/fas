# PCSO FAS Technical Manual (MP 23-20)

For the developers and technical staff who maintain the PCSO Financial Accounting System: how it is built, the rules
the code follows, and how to change it safely. Installing and running it is in the
[installation and deployment guide](../ops/installation-and-deployment.md), operating it in the
[operations manual](../ops/operations-manual.md), and configuring it in the
[administrator guide](../ops/administrator-guide.md).

## 1. The system in one page

| Part | What it is |
|---|---|
| Back end | One Spring Boot 3.5 application on Java 21: a **modular monolith** of 25 modules (Spring Modulith 1.4), JPA/Hibernate and `JdbcClient` over SQL Server, Flyway migrations, Spring Security with Microsoft Entra ID (OpenID Connect) |
| Database | One Microsoft SQL Server Enterprise database; one schema per module (`acct`, `ap`, `cash` …) |
| Front end | React 19, TypeScript, Vite, MUI, TanStack Query; a single-page application packed into the back-end jar (profile `spa`), so the browser talks to one origin |
| Outside systems | Entra ID (sign-in), SMTP (e-mail), ClamAV (upload scanning), webhooks to other PCSO systems through a transactional outbox, payment gateways, BIR EIS (transport pending PCSO) |

The diagrams are in [docs/technical/uml](../technical/uml/README.md): architecture, deployment, data flow, the module
dependencies, each module's published types, use cases, activities, sequences and document states. The database is
in the [data dictionary and ERDs](../technical/README.md); the API in `frontend/src/api/openapi.json`; the reports in
the [report catalogue](../technical/reports.md) with their [lineage](../technical/lineage.md).

## 2. Source layout

```
backend/
  pom.xml                         dependencies (versions pinned; security overrides commented with their advisory)
  src/main/java/ph/gov/pcso/fas/
    FasApplication.java
    <module>/                     the module's published API: interfaces, records, events (other modules may use these)
    <module>/internal/            everything else: entities, repositories, services, controllers, jobs
    shared/                       the shared kernel (below)
  src/main/resources/
    application.yml               every setting with a secure default; secrets only from the environment
    db/migration/V*.sql           Flyway migrations, append-only
  src/test/java/...               unit, web, architecture and SQL Server integration tests
  src/test/java/localportal/      the local demo portal (LocalPortal, DemoData: synthetic data only)
  deploy/sql/                     database roles, backup and restore-test scripts
frontend/
  src/App.tsx                     routes
  src/app/                        layout, menu (nav.ts), theme, session, shared components, charts
  src/pages/                      one file per screen (and its sub-pages)
  src/api/                        client.ts (fetch with CSRF), types.ts, openapi.json, endpoints.ts
  e2e/                            Playwright browser tests
docs/                             TOR, traceability (phase0), increments (phase1), technical, ops, manuals, samples
scripts/sca.py                    dependency vulnerability check (OSV)
```

### The modules

Business: accounting, financialreporting, budget, cashmanagement, checkmanagement, bankreconciliation, accountspayable,
suppliers, accountsreceivable, revenueallocation, billing, procurement, inventory, fixedassets. Platform: workflow,
imports, documents, notifications, integration, identity, organization, systemconfiguration, audit, operations, and
the shared kernel. What each uses is in the generated
[component diagram](../technical/uml/components.md).

## 3. Rules the code follows (and the tests that enforce them)

| Rule | Why | Enforced by |
|---|---|---|
| A module uses another only through its published API (root package or named interface), never its `internal` package, and there are no cycles | modules can be understood and changed one at a time | `ModularityTest` (Spring Modulith `verify()`) |
| A module owns its tables; others read them only through its API or a published view (`org.v_unit`, `sup.v_supplier`) | no hidden coupling through the database | review; the [lineage](../technical/lineage.md) shows who reads what |
| Never floating point for money, rates or quantities: `BigDecimal`, SQL `DECIMAL(19,4)` | exact amounts | `ArchitectureTest` |
| No business logic or persistence in controllers | one place for rules and permission checks | `ArchitectureTest` |
| All SQL through `JdbcClient` or JPA with bound parameters; dynamic parts only from allow-lists (sort columns, ad hoc fields) | SQL injection | `ArchitectureTest`; an injection probe found nothing (increment 45 notes) |
| Every service method checks its permission on the server (`access.require(...)`); the menu only hides what the user cannot use | the browser is not trusted | web and integration tests per module; `shell.spec` E2E |
| Policies, rates, limits, account mappings and formats are **settings**, approved by a second person and effective-dated — never code | PCSO changes them without a release | review; [settings catalogue](../technical/settings.md) |
| Released migrations are never edited; every change is a new `V<major>_<minor>__<name>.sql` | Flyway checksums; reproducible databases | `MigrationIT` |
| No secret in configuration or source; secure defaults, relaxations only by explicit setting | TOR 27.2.11 | `SecureConfigurationTest` |
| Documents are never edited after approval: they are reversed, cancelled through approval, or replaced | audit trail | state rules in each service; [states](../technical/uml/states.md) |
| Generated documents are kept current | documentation that cannot drift | `SchemaDocsIT`, `UmlDocsTest`, `OpenApiSpecIT`, `reports.py` |

## 4. The shared kernel and the platform services a module uses

| Need | Use | Notes |
|---|---|---|
| Check a permission | `shared.security.AccessGuard` (`require`, `can`, scopes) | implemented by identity |
| Today's business date | `shared.time.BusinessClock` | never `LocalDate.now()`: tests and the demo set the date |
| An error the user can act on | `shared.error.Errors` (`RuleViolation`, `Conflict`, `NotFound`, …) | `ProblemDetailsAdvice` turns them into RFC 7807 responses with a stable code; unexpected errors are logged through `ErrorRecorder` with a reference the user can quote |
| Post to the general ledger | `accounting.PostingApi.post(...)` inside the document's own transaction | the only way anything reaches the ledger; posting rules map events to accounts (settings) |
| Approval | `workflow.WorkflowApi.start(...)`; react to `WorkflowEvents.InstanceCompleted` in a `*WorkflowListener` | the engine refuses a maker approving their own document, handles thresholds, escalation, delegation and return |
| An official number | `systemconfiguration.NumberingApi` | allocated in the caller's transaction; a failed save leaves no gap; voided numbers are recorded |
| A setting | `systemconfiguration.ConfigLookup.effective(key, date)` | only approved values effective on the business date; missing value → a refusal naming the setting |
| User validation rules | implement `ValidationTarget`, call `DataValidation` on save/submit | rules are configuration (approved) |
| Audit | `audit.AuditTrail.record(AuditEntry.of(...))` | append-only, hash-chained (`AUDIT_CHAIN` recovery check) |
| Notify a user | `notifications.NotificationApi.notify(...)` | in-app always; e-mail/SMS queued in the transaction |
| Tell another system | `integration.OutboxApi.enqueue(...)` | stored with the business change, delivered by the relay with retries and a dead-letter state |
| Attachments | `documents.AttachmentApi` | type and size limits, malware scan, access through the owning module's policy |
| Printable document | implement `documents.DocumentDataSource` | rendered through PCSO's approved, versioned templates; reprints logged |
| Bulk upload | implement `imports.ImportType` | the standard pipeline: template, checks, preview, approval, commit, error report |
| Scheduled alert | implement `notifications.AlertSource` | users subscribe on My alerts |
| Home page figure or chart | a `DashboardFigure` or `DashboardTrend` bean | shown to users holding its permission |
| Accomplishment report, cash forecast, ad hoc reports | implement `MonthlyActivity`, `CashForecastSource`, `AdHocDataset` | gathered from every module |
| Recovery check, retention | implement `IntegrityCheck`, `RetainedRecords` | run from Operations |
| Paged, sorted lists | `shared.web.PageView` | sort columns from an allow-list |

## 5. A request, end to end

1. The browser sends the request with the session cookie and, for a change, the CSRF header (`api/client.ts` does
   both). Other systems use an API key or an OAuth client token instead.
2. Spring Security authenticates it (Entra ID session, API key or token) and checks CSRF. Only health, the SPA's
   static files, sign-in and the signed payment callbacks are open.
3. The operations filters then: write the transaction log, apply the rate limit, and replay a repeated request with
   the same `Idempotency-Key` instead of doing it twice.
4. The controller binds and validates the input and calls one service method.
5. The service checks the permission, applies the rules, writes the module's tables, and calls the platform
   services above. Everything happens in one transaction: the document, its journal, its audit entry, its
   notifications and its outbox messages commit together or not at all.
6. Errors come back as problem details with a code and a message the screen shows as it is.

## 6. Data and migrations

- One schema per module; tables have `id` (internal), `public_id` (the only identifier the API and screens use),
  `row_version` (optimistic locking: a change from an older copy is refused), and `created_*`/`updated_*` or the
  document's own `prepared_by/at`, `approved_by/at` columns.
- Allowed values are check constraints; amounts `DECIMAL(19,4)`; dates `DATE`, times `DATETIME2(3)` in UTC.
- To change the schema, add the next `V<major>_<minor>__<name>.sql`, with a comment above each new table and
  beside each new column (they become the data dictionary). Then regenerate the documents (§9).
- Reference data that PCSO owns (chart of accounts, rates, formats) is loaded through imports or configuration,
  never seeded by a migration. The demo loads synthetic data in `localportal/DemoData.java`.

## 7. Security design

The details and the deployment hardening are in [secure configuration](../ops/secure-configuration.md).
- Sign-in: Entra ID OpenID Connect with PKCE; the FAS keeps no passwords. Sessions are in the database, time out
  when idle and are ended on the server at sign-out.
- Authorization: roles grant permissions; segregation-of-duties pairs cannot be held together; a grant is approved
  by a second administrator; the maker of a document can never approve it.
- Data: bank account numbers are masked and revealed only with a reason, which is audited. Attachments are scanned.
  CSV exports neutralize spreadsheet formulas, and exports are audited.
- Monitoring: failed sign-ins, refused permissions, rate-limit hits, refused bank-number reveals and sign-in
  attempts by inactive users become security events; repeated patterns alert the security administrators.
- Supply chain: `python3 scripts/sca.py` checks every Maven and npm dependency against OSV. Waivers need a reason
  and an expiry date.

## 8. Front end

- Each screen is in `src/pages`, routed in `App.tsx` and listed in the menu in `src/app/nav.ts`, with the
  permissions that show it. Showing is only presentation: the server decides.
- All API calls go through `api()` in `src/api/client.ts`. The contract test fails if the UI calls an endpoint or
  method that the exported OpenAPI does not have.
- Look and feel: always light, in the PCSO logo's colours (`brand` in `src/app/theme.ts`). Compact inputs, grouped
  menu, notifications only through the header bell, no raw codes on screen.
- Lists use `app/paging.tsx` (server paging and sorting); documents show **Show history** (`DocumentHistory.tsx`)
  and print through `PrintDocument.tsx`.

## 9. Building, testing and documentation

| Command (in `backend` unless shown) | What it does |
|---|---|
| `source ../.tools/env.sh` | puts the project's JDK 21 and Node 22 on the path |
| `./mvnw test` | unit, web, architecture, modularity and wiring tests, and the UML generator check (no Docker) |
| `./mvnw verify` | all of the above plus the SQL Server integration tests (Testcontainers, SQL Server 2025) |
| `./mvnw verify -Dit.test=SchemaDocsIT -Dfas.docs.write=true` | regenerate the data dictionary, ERDs, catalogues, use cases and workflow activities |
| `./mvnw test -Dtest=UmlDocsTest -Dfas.docs.write=true` | regenerate the component and class diagrams |
| `./mvnw verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=OpenApiSpecIT -Dfas.openapi.write=true`, then `npm run gen:api` in `frontend` | regenerate the API description and the UI's endpoint list |
| `python3 docs/phase0/tools/reports.py` (repository root) | regenerate the report catalogue and lineage |
| `python3 docs/phase0/tools/inventory.py` | regenerate the system inventory against the TOR |
| `npm test`, `npm run typecheck`, `npm run build` (in `frontend`) | unit tests, the API contract test, type checking, production build |
| `npm run e2e` (in `frontend`) | browser tests against the local portal on :8181 (started if it is not running) |
| `python3 scripts/sca.py` (repository root) | dependency vulnerability check; run before every release |

The test plan is in [test-plan.md](test-plan.md).

## 10. Changing the system: a checklist

1. Find the module that owns the data. If another module needs it, add to the owner's published API; do not reach
   into its `internal` package or tables.
2. Schema change: a new migration, commented (§6).
3. Rules in the service, with `access.require`, `BusinessClock`, `Errors`; settings for anything PCSO decides.
4. Approval through `WorkflowApi` and a workflow definition; ledger effects through `PostingApi` and posting rules;
   numbers through `NumberingApi`; audit every change.
5. Controller: thin. Screen: labels in PCSO's words, no raw codes; add it to `nav.ts` with its permissions.
6. Tests: a unit or web test for the rules and permissions, an SQL Server integration test for the queries and the
   transaction, a browser test for a new screen flow.
7. Regenerate the API description and endpoint list, the schema and UML documents and the report catalogue (§9);
   the build fails until you do.
8. Record the change in the increment notes and the requirements register (`docs/phase0/tools/progress.py`), and
   in the [release notes](release-notes.md).
