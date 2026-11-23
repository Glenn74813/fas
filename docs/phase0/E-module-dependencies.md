# E. Module Dependency Map

## 1. Module set

The 31 domains suggested in MP §4.2 are kept as packages. A few are grouped into one deployable module where they share invariants and would otherwise need chatty cross-module transactions (PROP):

| Module | Contains MP domains | Rationale |
|---|---|---|
| `identity` | identity | |
| `organization` | organization | |
| `systemconfiguration` | systemconfiguration (+ numbering, currency, tax rules) | Every module needs effective-dated config and numbering |
| `audit` | audit | |
| `workflow` | workflow, notifications, digital-signatures | One approval and notification engine |
| `documents` | attachments, templates, print log | Shared |
| `imports` | import/export framework | Shared |
| `integrations` | integrations + adapters (bir, bank, lottery, hris, csis, gateway, sms, email) | Anti-corruption layer |
| `accounting` | accounting, chartofaccounts, journal, periodclosing | GL invariants must be enforced in one place |
| `financialreporting` | financialreporting, reporting | |
| `cashmanagement` | cashmanagement, collections, deposits | |
| `checkmanagement` | checkmanagement | |
| `bankreconciliation` | bankreconciliation | |
| `suppliers` | suppliers | Shared by AP, procurement, PPE |
| `accountspayable` | accountspayable, disbursements | |
| `accountsreceivable` | accountsreceivable (agents, remittances, dunning) | |
| `revenueallocation` | revenueallocation | |
| `budget` | budget (+ PPMP/APP ledger) | |
| `procurement` | procurement | |
| `inventory` | inventory, warehouses (+ receiving/IAR) | Receiving shared with fixedassets |
| `fixedassets` | fixedassets (PPE + semi-expendable) | |
| `billing` | billing, einvoicing, e-payments | |
| `recordsretention` | recordsretention, backup records | |

## 2. Dependency graph

Arrows point from a module to what it depends on. No cycles are allowed (enforced in CI).

```mermaid
flowchart BT
  identity --> audit
  organization --> identity
  systemconfiguration --> organization
  workflow --> systemconfiguration
  documents --> systemconfiguration
  imports --> documents
  integrations --> systemconfiguration
  accounting --> workflow
  accounting --> imports
  budget --> accounting
  financialreporting --> accounting
  suppliers --> workflow
  cashmanagement --> accounting
  checkmanagement --> cashmanagement
  bankreconciliation --> checkmanagement
  bankreconciliation --> integrations
  accountspayable --> suppliers
  accountspayable --> budget
  accountspayable --> checkmanagement
  procurement --> budget
  procurement --> suppliers
  inventory --> procurement
  fixedassets --> inventory
  accountspayable -. "PO / receipt refs (read API)" .-> procurement
  accountsreceivable --> cashmanagement
  accountsreceivable --> integrations
  revenueallocation --> accountsreceivable
  billing --> accountsreceivable
  billing --> integrations
  recordsretention --> documents
```

`audit` depends on nothing. Every module depends on `audit`, `identity`, `organization` and `systemconfiguration`; those edges are omitted for clarity.

**Breaking would-be cycles.** AP needs PO and receipt data from procurement and inventory (3-way match), and procurement needs AP payment status. The rule: **AP reads procurement and inventory through their published read APIs, and procurement learns about payments only through `DvPaid` events.** No synchronous call goes back up the graph.

## 3. Build order (gates)

| Tier | Modules | Must be done before |
|---|---|---|
| T0 Platform | build, CI/CD, environments, Flyway baseline, error model, OpenAPI, test harness | everything |
| T1 Foundation | audit · identity (Entra, RBAC, SoD) · organization · systemconfiguration (versioned config, numbering, currency, calendar) | any business module |
| T2 Shared services | workflow (+ notifications) · documents/attachments · imports framework · integrations skeleton (outbox, adapter SPI, simulators) | any document with approvals, uploads or external calls |
| T3 Accounting core | COA · periods · journal/posting engine · GL balances · trial balance · basic FS framework | **any subledger** |
| T4 Control services | budget availability (hard/soft) · fund availability · suppliers master · bank accounts / fund mapping | AP, procurement, checks, transfers |
| T5 Financial operations | cash/collections/deposits → checks → bank recon · AP · AR/agents · revenue allocation | billing, full reporting |
| T6 Supply chain | procurement (PPMP/APP/PR/canvass/PO) → inventory/receiving/IAR → fixed assets | AP 3-way match goes live (AP can run on manual matching until then) |
| T7 Revenue documents | billing → e-invoice/e-AR → BIR EIS adapter · payments | |
| T8 Completion | full report set, consolidation, records retention/archiving, migration tooling | UAT |

**Critical path:** T0 → T1 → T2 (workflow) → T3 (posting engine) → T5 (AP, cash) → T8 reports → migration → UAT. Any slip in the posting engine or workflow moves every later milestone. See RK-S02.

## 4. Shared-service contracts (published module APIs)

| API | Owner | Key operations | Consumers |
|---|---|---|---|
| `PostingApi` | accounting | `post(PostingRequest)` → journal id (idempotent); `reverse(journalId, reason, date)`; `validate(PostingRequest)` | all subledgers |
| `PeriodApi` | accounting | `isOpenFor(date, module)`; `resolvePeriod(date, adjustmentFlag)` | all |
| `BudgetApi` | budget | `check(BudgetCheckRequest)` → OK/WARN/BLOCK; `commit/release/transfer(stage)` | procurement, AP, journals |
| `FundAvailabilityApi` | cashmanagement | `available(bankAccount, fund, date)`; `reserve(...)` for check issuance | checks, fund transfers, revenue allocation |
| `NumberingApi` | systemconfiguration | `allocate(seriesCode, scope)`; `markVoid(number, reason)` | all document modules |
| `WorkflowApi` | workflow | `submit(docRef, context)`; `actions(docRef, user)`; events back | all |
| `ConfigApi` | systemconfiguration | `effective(key, date, scope)` | all |
| `AuditApi` | audit | `record(AuditEvent)` (same transaction) | all |
| `AttachmentApi` | documents | `store`, `link`, `stream` (authorization callback) | all |
| `ImportApi` | imports | register an import type definition | journals, bank, AR, migration |
| `SupplierApi` | suppliers | lookup, status check (blocked/on-hold) | AP, procurement, PPE |
