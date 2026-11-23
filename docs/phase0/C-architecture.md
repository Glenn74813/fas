# C. Architecture Proposal

Status codes: **MAND** = required by the master prompt / TOR · **PROP** = our proposal, needs PCSO approval.

## 1. Overview

```mermaid
flowchart LR
  subgraph Users
    B[Browser: Edge/Chrome/Firefox/Safari/Opera]
    SC[Barcode / RFID scanner]
    LP[Thermal label printer]
  end
  subgraph Edge["DMZ / Edge"]
    WAF[WAF + Reverse proxy\nTLS termination]
  end
  subgraph App["Application tier (≥2 instances)"]
    SPA[Static SPA\nReact+TS+Vite]
    BFF[FAS Backend\nSpring Boot modular monolith\nREST /api/v1 + BFF session]
    WRK[Worker profile\nSpring Batch, schedulers,\noutbox relay, integrations]
  end
  subgraph Data["Data tier"]
    SQL[(SQL Server Enterprise\nAlways On AG)]
    OBJ[(Object storage\ndocuments, exports, archives)]
    KV[Key Vault / HSM]
  end
  subgraph Ext["External"]
    ENTRA[Microsoft Entra ID]
    BIR[BIR EIS]
    BANK[Banks: statements,\nPositive Pay, EFT]
    LOT[Lottery systems\nsales / remittance / ONCOLL]
    HRIS[HRIS]
    CSIS[Charity Services IS]
    PG[Payment gateways]
    MAIL[Email relay]
    SMS[SMS gateway]
    AV[Malware scanner]
  end
  B --> WAF --> SPA
  WAF --> BFF
  BFF <--> ENTRA
  BFF --> SQL
  WRK --> SQL
  BFF --> OBJ
  WRK --> OBJ
  BFF --> KV
  WRK --> BIR & BANK & LOT & HRIS & CSIS & PG & MAIL & SMS
  BFF --> AV
  LP -. ZPL via print agent .- B
  SC -. keyboard wedge .- B
```

## 2. Backend: modular monolith (MAND)

- **One deployable**, Spring Boot on Java 17, run with two profiles: `api` (HTTP) and `worker` (batch, schedulers, outbound integration). Both use the same codebase and image, and can be co-located in small environments. (PROP: the split lets heavy batch and reports run without starving interactive traffic.)
- **Module boundaries enforced by Spring Modulith** (PROP). Each module is a top-level package (`ph.gov.pcso.fas.<module>`). Only its `api` sub-package is visible to other modules. A CI test (`ApplicationModules.verify()`) plus ArchUnit rules fail the build on cyclic or illegal dependencies.
- **Cross-module calls:**
  - *Synchronous, same transaction:* posting to the GL, budget availability checks, number allocation, fund availability. Called through the owning module's `api` interface. These must be atomic with the business document.
  - *Asynchronous:* notifications, BIR submission, report pre-computation, integration exports. Uses **domain events persisted in a transactional outbox** (Spring Modulith event publication registry on SQL Server) and relayed by the worker. No external broker is needed in v1. (PROP; avoids introducing Kafka/RabbitMQ without justification. Azure Service Bus or another broker can be slotted in behind the relay later.)
- **Layering inside each module:** `web` (controllers, DTOs, validation) → `application` (use cases, `@Transactional` boundaries) → `domain` (entities, value objects, policies; no Spring web types) → `infrastructure` (JPA repositories, adapters). Business rules live in `domain`, never in controllers.
- **Persistence:** Spring Data JPA/Hibernate for transactional writes. Read-heavy reports use **plain SQL through Spring `JdbcClient` against reporting views** (PROP), because ORM is the wrong tool for large aggregations. All SQL is parameterized.
- **Migrations:** Flyway, versioned scripts per module (`db/migration/<module>/V<yyyymmddhhmm>__desc.sql`). Repeatable scripts for views and procedures. Migration tests run against SQL Server in Testcontainers.
- **Batch:** Spring Batch for imports, depreciation runs, allocation runs, period close jobs, dunning and archive. Restartable via job repository tables in SQL Server. Scheduling uses Spring scheduler plus a DB lock (ShedLock, PROP) so only one node runs a given job.
- **Reports and forms:** **JasperReports (LGPL)** for pixel-accurate government forms and statements to PDF (PROP). Apache POI for Excel. Report definitions and FS line mappings are stored as data and versioned. A licensing review of every dependency is recorded in the SCA report.

### Proposed library set (all PROP, subject to licence review)

| Concern | Choice | Licence |
|---|---|---|
| Runtime | Eclipse Temurin 17 | GPLv2+CE |
| Framework | Spring Boot 3.x, Spring Security, Data JPA, Batch, Modulith | Apache-2.0 |
| DB driver / migrations | mssql-jdbc, Flyway (community) | MIT / Apache-2.0 |
| API docs | springdoc-openapi | Apache-2.0 |
| Reports | JasperReports Library, Apache POI, OpenPDF | LGPL / Apache-2.0 / LGPL-MPL |
| Testing | JUnit 5, Testcontainers (mssql), REST Assured, ArchUnit, Playwright | EPL/MIT/Apache |
| Mapping | MapStruct | Apache-2.0 |
| Resilience | Resilience4j | Apache-2.0 |
| Locking | ShedLock | Apache-2.0 |

## 3. Frontend (MAND: React + TypeScript + Vite)

- SPA served as static assets from the same origin as the API (avoids CORS in production).
- **Component library: MUI (MIT core)** (PROP). Data grids use MUI X *community* or TanStack Table; no commercial grid that would break the "unlimited licence" requirement.
- **API client generated from OpenAPI** (orval or openapi-typescript) with TanStack Query for caching. Every error is rendered from RFC 9457 Problem Details.
- Forms: React Hook Form + Zod schemas generated or aligned with server Bean Validation. **The server is authoritative.** Client-side validation exists only for user feedback.
- Routing by module. The permissions bundle from `/api/v1/me` hides navigation the user can't use. This is presentation only.
- Recoverable drafts: server-side `draft` records for financial documents; local autosave only for unsent form state.
- Accessibility target **WCAG 2.2 AA** (PROP). Automated axe checks in Playwright.
- Barcode scanners work as HID keyboard wedges; no driver needed. Label printing goes through a small **local print agent** that receives ZPL over localhost, or through network-attached printers. Browsers cannot drive USB printers reliably, so we don't claim they can (MP §10.5).

## 4. Identity and session (MAND: Entra ID)

```mermaid
sequenceDiagram
  participant U as Browser
  participant F as FAS backend (BFF)
  participant E as Entra ID
  U->>F: GET /app (no session)
  F->>U: 302 to Entra authorize (OIDC code + PKCE)
  U->>E: Sign in + MFA (Conditional Access)
  E->>U: 302 back with code
  U->>F: /login/oauth2/code/entra?code=…
  F->>E: Token request (confidential client, cert credential)
  E->>F: ID token + access token
  F->>F: Map oid → fas_user; load RBAC; create server session
  F->>U: Set-Cookie: session (HttpOnly, Secure, SameSite=Lax)
  U->>F: API calls with cookie + CSRF header
```

- **Backend-for-frontend pattern** (PROP): tokens never reach browser JavaScript. Sessions are stored server-side in SQL Server (Spring Session JDBC) so they work across nodes and can be revoked immediately.
- Entra **object ID (oid)** is the immutable user key. UPN and email are attributes only.
- **Authorization is application RBAC** (see F). Entra group membership can optionally pre-provision role requests, but each role grant is approved inside FAS and audited.
- Service-to-service integrations use OAuth2 client credentials, or mTLS where a partner requires it. Every partner gets its own client and scopes.
- SAML 2.0 and LDAP only if a confirmed consumer needs them (CL-006).

## 5. Workflow engine (MAND: configurable)

PROP: a **purpose-built, table-driven approval engine** inside the `workflow` module, rather than a BPMN engine. The requirements are approval routing (levels, amounts, funds, org, delegation, SoD, SLA, escalation), not general process orchestration. A BPMN engine (Flowable/Camunda) adds a large surface and licence questions; Camunda 8 is not open source for production.

- `workflow_definition` (document type) → `workflow_version` (effective-dated, approved) → ordered `workflow_step` rows with routing rules (role, org scope, amount bands, fund) → `workflow_instance` / `approval_task` at runtime.
- Workflow changes themselves go through approval (a meta-workflow).
- SoD rules are evaluated at task assignment **and again at action time**: preparer ≠ approver, no two steps by the same person, no self-delegation loops.
- The engine is invoked by every module through `WorkflowApi.submit(docRef)` and calls back via events (`DocumentApproved`, `DocumentRejected`, `DocumentReturned`).

## 6. Import pipeline (MAND §18)

A single `imports` framework. Each import type plugs in a definition: template, column schema, row validator, reference validator, duplicate key, control totals and committer.

```
UPLOADED → SCANNED → PARSED → VALIDATED (errors/warnings) → PREVIEWED
  → [APPROVAL] → COMMITTING (checkpointed chunks) → COMMITTED → RECONCILED
  (FAILED / REJECTED / CANCELLED; resumable from last checkpoint)
```

- Parsing and validation run in staging tables (`import_row`). Nothing touches financial tables until commit.
- **Financial imports commit all-or-nothing per batch** (PROP, see G §5). Non-financial master data may commit in chunks with checkpoints.
- Duplicate protection: SHA-256 hash of the file, plus a business duplicate key (e.g., `game+draw_date+branch+source`), plus an idempotency key on the resulting posting.

## 7. Storage

- **SQL Server**: every structured and financial record.
- **Object storage**: attachments, generated PDFs, exports and archives. Azure Blob on cloud. On-prem, an S3-compatible store or an SMB share behind the storage adapter. *MinIO is AGPL; it needs a licence review before PCSO adopts it* (CL-007). The DB stores the key, size, MIME type, SHA-256, uploader and malware-scan result. Downloads are streamed through the app after an authorization check; no public URLs.
- WORM or immutable storage tier for archived records and audit exports, where the platform supports it.

## 8. Security architecture (detail in F)

- WAF → TLS 1.2+ (prefer 1.3) → app. HSTS, strict CSP (no inline script), `X-Content-Type-Options`, `frame-ancestors 'none'`.
- CSRF tokens for cookie sessions; same-origin SPA, so CORS stays disabled.
- Rate limiting at the edge and per user/client in the app (Bucket4j, PROP).
- SQL Server: TDE for at-rest encryption. Column-level protection for TIN, bank account numbers and similar fields uses **Always Encrypted or application-level AES-256-GCM** with keys in Key Vault/HSM (PROP; Always Encrypted limits querying, so the choice is per column). The app login has no `DELETE` on financial tables and no DDL rights. Migrations run under a separate deploy principal.
- Secrets live in Key Vault (cloud) or HashiCorp Vault/CyberArk (on-prem, licence review). Never in the repo; gitleaks runs in CI.

## 9. Observability

- Structured JSON logs with correlation IDs. OpenTelemetry traces and metrics exported to PCSO's approved stack (Azure Monitor, Elastic or Grafana; CL-007).
- The **business audit log** (F §5) is separate from technical logs, with different retention, access and tamper evidence.
- Health endpoints, plus dashboards for job failures, integration queue depth, BIR submission backlog, import errors and posting failures.

## 10. Deployment

```mermaid
flowchart TB
  subgraph Prod["Production site"]
    LB[Load balancer / WAF]
    A1[app node 1 api]; A2[app node 2 api]; W1[worker node 1]; W2[worker node 2 standby]
    P[(SQL AG primary)]; S[(SQL AG sync secondary)]
    O[(Object storage)]
  end
  subgraph DR["DR site"]
    D[(SQL AG async secondary)]; OD[(Replicated object storage)]
    DA[app nodes cold/warm]
  end
  LB --> A1 & A2
  A1 & A2 & W1 --> P
  P <--> S
  P -. async .-> D
  O -. replicate .-> OD
```

- **Containers** (OCI images) run on AKS, Azure Container Apps or VMs in the cloud, or on Kubernetes/VMs on-prem. The same image goes to every environment (PROP; the final platform is CL-007).
- Environments: dev → test → staging (production-like, masked data) → prod. Configuration comes per environment from the secrets store; there are no environment-specific builds.
- CI/CD: build → unit tests → SCA (OWASP Dependency-Check/Trivy) → SAST → container scan → integration tests (Testcontainers SQL Server) → deploy to test → E2E (Playwright) → manual promotion to staging and prod with change approval.
- **Database migrations are backward compatible** across one release (expand/contract), so each app release can be rolled back without restoring the DB.

## 11. Decisions requested from PCSO

| # | Decision | Our proposal |
|---|---|---|
| AD-01 | Module boundary enforcement | Spring Modulith + ArchUnit |
| AD-02 | Async mechanism | Transactional outbox on SQL Server; no broker in v1 |
| AD-03 | Workflow engine | Purpose-built table-driven engine |
| AD-04 | Report engine | JasperReports Library + POI |
| AD-05 | UI component library | MUI (MIT) + TanStack Table |
| AD-06 | Session model | BFF with server-side sessions (no tokens in browser) |
| AD-07 | Column encryption | Per-column choice of Always Encrypted vs app-level AES-GCM |
| AD-08 | Hosting target | Pending PCSO (CL-007) |
| AD-09 | Java/Spring version line | **Owner decision 2026-10-22: Java 21 + Spring Boot 3.5.16 for Phase 1.** TOR 27.1.7 requires the latest commercial versions of components; Recommend the current Java LTS and the current Spring Boot major. Java 17 / Boot 3.x only if PCSO confirms in writing that it satisfies 27.1.7 (CL-004) |
| AD-10 | Digital signatures (TOR 27.5.11–12) | A signing step behind an adapter in the workflow engine, so any approval can require a signature; provider per CL-039 |
| AD-11 | Budget hard-control override (TOR 21.4) | A dedicated override-approval task in the workflow engine (G §6) |
