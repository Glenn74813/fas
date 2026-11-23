# Phase 2 · Increment 3: Accounting core

**Date:** 2026-10-22 · **Scope:** I §1 Phase 2, T3 core: chart of accounts, fiscal years and periods, the posting engine, manual/imported/system journals, approval, reversal and auto-reversal, GL balances, trial balance and GL inquiry.
**Status:** built and tested on SQL Server 2025 (§2). Not yet built from Phase 2: recurring journals, year-end closing, the financial-statement framework, budget control, bank accounts and the supplier master (§5). Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Chart of accounts | Stable code and type per account, with **effective-dated versions** of everything that can change: title (up to 1,000 characters), parent, detail/summary, control account and subledger type, active. Multi-level: a parent must be a summary account of the same type, and cycles are refused. **Every new account and every change is a request approved through `ACCT_COA_CHANGE`** by someone other than the requester; the rules are re-checked on approval. No delete: accounts are deactivated from a date. A summary account that has postings cannot become a parent; one with children cannot take entries. Chart "as of" any date, version history. **Chart upload** (`ACCOUNTS` import type) for the initial load, with parents from earlier rows. | TOR 3.1–3.7, 1.9–1.11 · MP-5.3-01…07 |
| Periods | Fiscal year = 12 monthly periods plus the **approved** number of adjustment periods (`accounting.adjustment-periods`, 12 + n ≥ 15, TOR 5.1). No value is seeded: fiscal years cannot be created until PCSO approves one. Status `FUTURE → OPEN → SOFT_CLOSED → HARD_CLOSED`. A soft close can be undone by the period manager. **A hard close is reopened only through an approved `ACCT_PERIOD_REOPEN` request.** Hard close is blocked while journals dated in the period are still draft or pending. Every transition is kept in `period_status_history` with its reason. | TOR 5.1–5.4 · MP-5.5-01…07 |
| Posting engine | `PostingApi` (G §3) is the only writer of `gl_balance`: validate → lock the period row → allocate the journal number from series `JEV` → mark posted → update balances (sorted keys, so concurrent postings don't deadlock) → link the source document → audit. Runs **inside the caller's transaction** (`MANDATORY`), so a subledger document and its journal commit together or not at all (TOR 1.5). **Idempotent** on the idempotency key and on source type + ref + event. Rules (`JournalRules`): at least two lines, one positive side per line, centavo precision, account exists/active/detail on the posting date, subledger reference on control accounts, fund active, org unit valid on the date, **balanced in total and per fund** (G §1 P1). | TOR 1.5, 4.1–4.4 · MP-5.1-01/02, MP-5.3-08/15 |
| Immutability | Database triggers: lines of a submitted or posted journal can't change; a posted journal header can change only to record its reversal; posted journals can't be deleted. Check constraints: posted ⇒ balanced, numbered, in a period; approver ≠ preparer. | MP-5.1-03 |
| Journals | Draft → submit (`ACCT_JOURNAL`, routed by amount, single fund and single org unit when there is one) → post on approval. **If the period closed meanwhile, the approval is rolled back.** Return sends the journal back to draft. Live validation shown on drafts (TOR 4.4). Copy any journal into a new draft (TOR 4.5). **Reversal** of a manual or imported journal via `ACCT_JOURNAL_REVERSAL`; subledger journals are reversed at their source (CL-056). **Auto-reversal** of accruals on their date (TOR 4.7), one transaction per journal, failures audited and retried. Journal search by number, text, account, status, type, source and dates. | TOR 4.1–4.9, 7.6 · MP-5.3-13/14, MP-5.4-01/02 |
| Journal upload | `JOURNALS` import type: one row per line grouped by `journal_ref`. The pipeline gained a **file-level check** (`ImportType.validateFile`): every journal must balance in total and per fund, with consistent header fields, or the whole file is rejected. Approval of the upload is the approval of its journals: they post with the uploader as preparer and the approver as approver. A `journal_ref` already imported is a duplicate. | TOR 4.8 · MP-5.4-03 |
| Reports | **Trial balance** by period, optionally by fund and org unit: opening, period debits/credits and closing per account, a balance check, CSV export (formula-neutralized). Until year-end closing exists, earlier years' income and expense are shown on one line, "unclosed results of prior years", so the trial balance still balances. **GL inquiry** for an account and date range with running balance and drill-down to the journal (and from there to source documents). | TOR 7.1, 14.2 |
| Frontend | Journal entries (search, editor with account lookup and an exact centavo balance indicator, detail with submit/edit/cancel/copy/reverse/print), Ledgers (trial balance with drill to GL, GL with drill to journal), Chart of accounts (tree as of a date, new/change requests, history), Fiscal periods (create year, open/close, reopening request). Approvals now link to the journal, chart or period being approved. | MP §21 |

**Seeded:** permissions `acct:*`, roles ACCOUNTANT, CHIEF_ACCOUNTANT, CONTROLLER (and read access for AUDITOR), six workflow definitions with **one** approval step each. **Not seeded (PCSO must approve before first use):** the adjustment-period count, the `JEV` number series and its format, the chart of accounts itself. Nothing in the code assumes PCSO's account codes, rates or thresholds.

## 2. Test evidence (run on 2026-10-22, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (incl. new **JournalRulesTest**, 9) | 88 | pass |
| SQL Server integration tests from increments 1–2 | 50 | pass |
| **AccountingIT** (new): 15 periods; approved journal numbered, posted, balances and TB/GL; unbalanced draft refused with reasons; control account needs subledger ref; preparer can't approve (SOD); soft close refuses subledger postings but admits an authorized adjustment; hard-closed date refused at submission; approval rolled back when the period closed; hard close waits for pending journals; reopening only with another person's approval; idempotent subledger posting with drill-back link; failed posting leaves nothing; immutability triggers; approved reversal nets to zero and can't be repeated; copy; auto-reversal on its date, never twice; COA change approval with history; journal upload posts each balanced journal, rejects an unbalanced file, refuses the same file twice and flags a re-uploaded journal as a duplicate | 15 | pass |

The first full run found two defects, both fixed and re-run:
- **Editing a draft failed** when line numbers were reused: Hibernate inserts new lines before deleting old ones, hitting the unique key. Fixed by flushing the removal first.
- A test expectation: re-uploading an identical file is refused by its hash before any row check, which is the intended behaviour. The test now checks both that and the duplicate-journal case.

```bash
cd frontend && npm run typecheck && npm test && npm run build
```

Frontend: 15 tests pass (6 new: centavo-exact draft totals, COA tree order, period moves, balance sides); typecheck and build succeed. The build warns that the bundle is over 500 kB; route-level code splitting is on the Phase 1 leftovers list.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Journal numbers | One series `JEV`, no scope dimensions, numbered at posting | CL-057 |
| Adjustment periods | Share the dates of the last month; posting goes to the lowest-numbered one that is not hard-closed | CL-056 (a) |
| Soft close | Subledger postings refused; manual/imported/reversal journals allowed if the approver holds `acct:period:post_soft_closed` (new permission, given to CHIEF_ACCOUNTANT) | G §9, CL-056 (b) |
| Reversing subledger journals | Only through the source document | CL-056 (c) |
| Imported journals | Approval of the upload = approval of each journal | One decision per file; the workflow can add levels |
| Multi-currency | Only PHP journals are accepted for now | CL-013 |
| Year-end | Not yet closed into equity; TB shows earlier years' results on one line | Year-end closing is next |
| Amounts in the browser | JSON numbers for display; the editor compares in centavos; the server does all arithmetic in `BigDecimal` | Amounts above about 90 trillion would lose display precision |

## 4. Migration

`V2_0__accounting.sql` (schema `acct`). V1_x migrations are unchanged. V2_0 is new in this increment and has only been applied to throwaway test databases, so it was adjusted in place while building; **from now on it is append-only too.**

## 5. Next

1. **Rest of Phase 2:** recurring journals, year-end closing, FS framework (line mappings) and first statements, budget ledger with hard/soft control and fund availability, bank accounts with fund mapping, supplier master.
2. **Phase 3 (financial operations):** collections and deposits, checks, bank reconciliation, AP, AR/agents, revenue allocation.
3. Phase 1 leftovers still open: Entra sign-in test, Playwright E2E, serve the SPA from the backend, OpenAPI client generation, SCA in the build, outbox relay, route-level code splitting.
