# Phase 2 · Increment 4: Budget control, suppliers, year-end, recurring journals, statements

**Date:** 2026-10-22 · **Scope:** the rest of I §1 Phase 2: budget ledger with hard/soft control, supplier master, year-end closing, recurring journals, the financial-statement framework.
**Status:** built and tested on SQL Server 2025 (§2). Bank accounts with fund mapping moved to Phase 3, where cash management uses them. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Budget (new module `budget`, schema `bud`) | **Budget lines** per fiscal year, fund, org unit and account. A line on a summary account covers every account below it; a line on a parent unit covers its children (nearest wins, CL-058). **Stages:** pre-commitment → commitment → actual → disbursed. `BudgetApi.move` adds, releases or transfers an amount, so each peso sits in exactly one stage (G §6, no double counting). The budget line row is locked during a movement, so two documents can't both spend the last peso. **Control mode per fund** (`budget.control-mode`, approved config, not seeded): HARD refuses unless an override for that document was approved by someone else (`BUDGET_OVERRIDE`), used once; SOFT refuses until the user gives an acknowledged reason, which is recorded. Movements are idempotent. **Original budget** loaded by the `BUDGET_LINES` upload; its approval is the budget's approval. **Amendments** (supplemental, reduction, realignment) through `BUDGET_AMENDMENT`: a realignment nets to zero per fund; a decrease can't go below what is committed or spent, re-checked on approval. **Reports:** utilization (budget, each stage, available, % used), the budget ledger per line, the override report. | TOR 21.1–21.9 · MP-9-03…07, 09, 11 |
| Suppliers (new module `suppliers`, schema `sup`) | Supplier master with the TOR 12.2 mandatory fields (name, address, TIN with branch code, contact person, phone or fax, email, payment terms, account group regular/one-time), tax category, reconciliation (GL control) account, PhilGEPS number. **One record per TIN + branch code.** Statuses ACTIVE, ON_HOLD, BLOCKED, INACTIVE (TOR 12.1, 12.5). **Every new supplier and every change (details, bank account, status) is approved through `SUPPLIER_CHANGE`** by someone else; maintaining and approving suppliers is a seeded SOD-06 role conflict. Bank account numbers are masked in every view and the audit trail; the full number is available only through `SupplierDirectory.paymentAccounts` for payment files. Bank changes are audited HIGH. Supplier upload (`SUPPLIERS`) with a file-level duplicate-TIN check. | TOR 12.1–12.9 · MP-7.1-01…04 |
| Year-end closing | `ACCT_YEAR_END` request once every monthly period is hard-closed, no journal is pending and an adjustment period is open. On approval one closing journal brings each income and expense balance (per fund and org unit) to zero against the approved equity account (`accounting.year-end-equity-account`, not seeded), dated the last day of the year. The year is then closed: postings into it are refused. | TOR 5.3 · MP-5.5-04 |
| Recurring journals | Templates (monthly, quarterly, annually; first run on day 1–28; optional end date). Each run creates a **draft** in the owner's name, which goes through the usual approval; a template never posts by itself. Lines are validated when the template is created. A failed run (owner lost the permission, account closed) is audited and retried. | MP-5.4-01 |
| Financial statements (new module `financialreporting`, schema `rpt`) | Statement layouts as data: HEADER, ACCOUNTS (sum of mapped accounts and everything below them) and TOTAL (sum of earlier lines) lines, with a "show credit as positive" flag. Two bases: BALANCE (as of the period end) and ACTIVITY (year to date). Layout versions are effective-dated and approved through `RPT_STATEMENT`. A statement run uses the layout in force on the period's last day and **lists accounts with balances that no line maps**, so a layout gap is visible. No COA/PCSO format is seeded (CL-010). New published `LedgerApi` (balances) and `ChartApi` (chart, periods, fiscal years) in accounting. | TOR 6.1–6.4 · MP-5.6-07/08, TOR-6.2 |
| Frontend | New pages: Budget (utilization with ledger drill-down, amendments with line editor, override report), Suppliers (search, detail with masked bank accounts, change/bank/status requests, history), Financial statements (run, layout editor), Recurring journals. Fiscal periods page gained year-end closing. Approvals link to every new document type. **Pages now load on first visit** (route-level code splitting); the main bundle is React and MUI core. | MP §21 |

**Seeded:** permissions and roles BUDGET_OFFICER, BUDGET_APPROVER, SUPPLIER_ADMIN, SUPPLIER_APPROVER (with their SOD-06 conflict), workflow definitions with one approval step each. **Not seeded:** budget control modes, the year-end equity account, statement layouts, budgets, suppliers.

## 2. Test evidence (run on 2026-10-22, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw clean verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: StatementLayoutTest, 3) | 91 | pass |
| SQL Server ITs from increments 1–3 | 65 | pass |
| **BudgetIT** (new): approved upload becomes the budget; summary account and parent unit cover detail charges; hard control blocks, override for that document only, requester can't approve it, used once; soft control needs an acknowledged reason, recorded; stage transfers and releases without double counting; idempotent movements; amendments approved, realignment must balance, decrease can't go below consumed | 7 | pass |
| **SupplierIT** (new): supplier exists only after another person approves; TOR 12.2 mandatory fields; TIN format and uniqueness; bank account approved and masked, full number only for payments; blocked supplier not active; upload with duplicate-TIN file check | 6 | pass |
| **YearEndAndRecurringIT** (new): closing before months are hard-closed refused; closing journal zeroes income/expense into equity; closed year refuses postings; recurring template creates one draft per run for its owner, stops after its end date; lines and run day validated | 3 | pass |
| **StatementIT** (new): no layout → refused; approved layout produces the statement; unmapped accounts listed | 1 | pass |
| **Total** | **173** | **pass** |

Frontend: typecheck, 18 tests (3 new for budget use %, TIN grouping and layout lists) and the production build pass.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Budget line resolution | Nearest account up the chart, then nearest unit up the structure | CL-058 (b) |
| Budget control when not configured | Refused with `BUDGET_CONTROL_NOT_CONFIGURED`; releases always allowed | No default mode is assumed |
| Override scope | One document, the stated excess, once | CL-058 (c) |
| Supplier statuses | Renamed during the increment to TOR 12.5's terms (ON_HOLD, BLOCKED) | V2_2 had only reached test databases |
| Supplier TIN | Digits only: 9 + optional 3/5-digit branch | CL-060 |
| Year-end | Closes per fund and org unit; no reopening of a closed year | CL-059 |
| Statement layouts | Data, approved, effective-dated; formats from PCSO/COA | CL-010 |
| Bank accounts + fund mapping | Moved to Phase 3 with cash management | I §1 listed it under Phase 2 T4 |

## 4. Migrations

`V2_1__budget.sql`, `V2_2__suppliers.sql`, `V2_3__year_end_recurring.sql`, `V2_4__financial_reporting.sql`. Like V2_0 they were adjusted in place while being built (only test databases have seen them); **from now on they are append-only.**

## 5. Next

1. **Phase 3 (financial operations):** bank accounts and fund mapping, collections (order of payment, receipts, cashier), deposits, checks (signatories, statuses, hard stop), bank statement import and reconciliation, AP (invoices, DVs per fund, tax computation from approved rules), AR/agents, revenue allocation. Their documents will call `PostingApi` and `BudgetApi`.
2. Phase 1 leftovers still open: Entra sign-in test, Playwright E2E, serving the SPA from the backend, OpenAPI client generation, SCA in the build, outbox relay.
