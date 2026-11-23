# Phase 3 · Increment 17: Books, ledgers and statements

**Date:** 2026-10-23 · **Scope:** the accounting books and the statements that the existing layout engine could not produce:
- the General Journal;
- subsidiary ledgers;
- the post-closing trial balance;
- a cost-centre trial balance;
- the monthly trend and cumulative balances of accounts;
- the statement of cash flows;
- the statement of changes in equity;
- comparative statements over up to five years.

MP-5.6-02, 5.6-03, 5.6-05, 5.6-06, 5.6-09, 5.6-14 to 5.6-16, 5.6-19, 5.6-23.

**Status:** built and tested on SQL Server 2025 (§2). Not available yet:
- the Prize, Charity and Operating fund utilization statements, and the COA/BIR books of accounts (blocked on formats, CL-010);
- consolidation with inter-fund eliminations;
- the matrix form of the changes in equity;
- pivot analysis.

All are in CL-082. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| General Journal | Posted journals (and later reversed ones, with their reversals) in posting-date order, with every line: account, title as of the date, fund, office, subledger, debit and credit.<br>Filters: dates, fund, journal type, source module. Totals; print; each journal number opens the journal. Capped at 2,000 journals per run, with a warning. | MP-5.6-03 |
| Subsidiary ledgers | For a subledger type (supplier, agent, employee, customer … as posted), optionally one control account: each party's opening balance, debits, credits and closing. The total equals the control account in the general ledger. Selecting a party shows its postings with a running balance. | MP-5.6-05 |
| Post-closing trial balance | For a closed fiscal year: every period including the adjustment periods that hold the closing journal. It shows whether income and expense are clear, or left open by an earlier year that was never closed. | MP-5.6-02 |
| Cost-centre trial balance | The trial balance of an office can include every office below it, as the structure stood at the period end. CSV too. | MP-5.6-19 |
| Account trend | For a year, each account (or an account and everything below it in the chart): opening balance, movement in each period, and cumulative balance at each period end. | MP-5.6-14, 5.6-16 |
| Statement bases | An ACCOUNTS line of a layout can take its own basis:<br>• the OPENING balance at the start of the fiscal year;<br>• the year's ACTIVITY;<br>• the CLOSING balance;<br>• the CASH_FLOW.<br>A statement as a whole can also be on the new CASH_FLOW basis. Lines without a basis follow the statement's, and the unmapped-accounts check uses it. | MP-5.6-06, 5.6-09 |
| Cash flows | Direct method by counterpart: for each posted journal that touches a cash account, its other lines carry the cash they brought in (a credit is an inflow).<br>• Transfers between cash accounts net out, and journals without cash do not count.<br>• The cash accounts are PCSO's `fr.cash-accounts` (account codes, each including the accounts below it; validated; not seeded).<br>• Opening and closing cash lines reconcile the statement to the books. | MP-5.6-06 |
| Changes in equity | A layout mixing the opening balance, the year's movements and results, and the closing balance (single column). | MP-5.6-09 |
| Comparatives | Any statement for a period can be compared with up to four earlier years. Each year is computed for the same period number with the current layout, so the columns are comparable. | MP-5.6-15 |
| UI | **Ledgers and books** gains the tabs *General journal*, *Subsidiary ledgers*, *Account trend* and *Post-closing trial balance*, and the trial balance gains *Include offices below (cost centre)*.<br>**Financial statements** gains *Compare with* (columns per year), print, the cash-flow basis, and a per-line *Amount* basis in the layout editor. | MP-5.6-23 |
| Demo portal | `fr.cash-accounts` = demo accounts 1-01 and 1-02, and an approved demo cash flow layout `CF-DEMO`. | — |

**Not seeded:** `fr.cash-accounts`, and every statement layout. The COA formats remain PCSO's (CL-010).

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 139 | pass |
| SQL Server ITs from increments 1–16, including the year-end test, which now also checks the post-closing trial balance:<br>• refused before the year is closed;<br>• afterwards, cash 70 debit and no income or expense row, in balance. | 144 | pass |
| **BooksIT** (new), General Journal:<br>• 4 journals in order, each balanced, with numbers and the subledger on its line;<br>• filtered by module and dates;<br>• an inverted range refused, and a user without report rights refused. | 1 | pass |
| **BooksIT** (new), subsidiary ledger: agent 150 debit, 100 credit, 50 closing, equal to the control account in the GL; from March, opening 50; detail running 150 → 50. | 1 | pass |
| **BooksIT** (new), trend: cash movement 600 in February and −200 in March, cumulative 400 at year end; an unknown account refused. | 1 | pass |
| **BooksIT** (new), cost centre: the child office's expense appears only with *include offices below*; cash nets to 400; in balance. | 1 | pass |
| **StatementBasesIT** (new), cash flows for the year:<br>• collections 600 (the credit sale moved no cash) and payments −200, net 400;<br>• opening cash 1,300 and ending 1,700, equal to cash per books, with the petty-cash transfer netted out;<br>• no unmapped accounts;<br>• the earlier-year column shows 300 collected, 1,000 contributed and 1,300 cash;<br>• more than four comparison years is refused. | 1 | pass |
| **StatementBasesIT** (new), changes in equity: opening 1,000, contributions 0, surplus 450, closing 1,450. | 1 | pass |
| **StatementBasesIT** (new), the `fr.cash-accounts` validator: unknown, empty, duplicate and malformed values are refused. | 1 | pass |
| **Total** | **290** | **pass** |

Frontend: typecheck and 45 tests pass; the API contract now covers 306 spec paths.

E2E (`npm run e2e`, cold start): **11 pass**. New:
- Carla's General Journal shows the demo journals.
- The demo cash flow statement shows opening and closing cash, with the comparison selector.

**Found while testing:**
1. SQL Server does not match a parameterised CASE in a SELECT list with the same CASE in GROUP BY. The trend query now computes the period once, in a derived table.
2. Fiscal years are limited to 2000–2200, which constrains test years.
3. A synthetic fund I added in a test broke MigrationIT's guard that only the three TOR funds exist. The test now isolates its figures by year and account instead.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Cash flow method | Direct, by counterpart account of each cash journal | CL-082 |
| Cash accounts | PCSO's `fr.cash-accounts`; descendants included | CL-082 |
| Changes in equity | Single-column layout | COA matrix format awaits the layout (CL-082) |
| Comparatives | Current layout applied to earlier years | CL-082 |
| Consolidation | All-funds statements add the funds; no eliminations | CL-082 |

## 4. Migrations

`V4_8__financial_reporting_bases.sql`: statement basis `CASH_FLOW`, and the setting `fr.cash-accounts`. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Accounts payable, check and cash reports still open:
   - Requests for Payment, payment registers, prepaid and accrued schedules;
   - batch check printing, stale checks with their journal entry, cash-flow forecasting;
   - the TOR 10.1.14 cash reports.
2. Error and transaction logs (TOR 27.4), and security hardening.
3. A reconciliation pass over the register.
