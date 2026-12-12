# TOR 15 (check disbursement and payment of accounts payable): evidence of compliance

Built in increments 91, 92 and 93, then 110 and 111 for the remaining gaps (2026-12-11). Each clause's design and audit
is in docs/phase1/tor-1-gap-closure.md under those increments; the decisions PCSO still has to make are in
[pcso-decisions.md](pcso-decisions.md). Screenshots per clause are in this folder once the browser walkthrough
(frontend/e2e/tor-15-evidence.spec.ts) has run on the local portal.

## Where each clause is met

| Clause | Requirement (short) | Where it is in FAS | Proven by |
|---|---|---|---|
| 15.1 | Cash requirement of items due | Cash position and forecast > Cash requirement | CashPositionIT, CashPositionMathTest |
| 15.2 | Source and application of funds per fund | Cash position and forecast > Sources and application of funds | CashPositionIT |
| 15.3 | Cash position and balance report per fund as of a date | Cash position and forecast > Cash balance | CashPositionIT |
| 15.4 | Issued and released checks consolidated per fund | Cash position and forecast > Checks per fund | CashPositionIT |
| 15.5 | Transactions tagged paid individually | Checks > Life cycle and tags > Paid tags; Paid outside FAS (ADA, auto-debit, bank debit) | CheckLifeCycleIT, CheckLifeCycleGapsIT |
| 15.6 | Cash balance per bank account, per department, branch or sector | Cash position and forecast > Cash balance, Report by | CashPositionIT |
| 15.7 | Checks monitored from preparation to release; stale list as of a date | Checks > Life cycle and tags > Monitor, Stale checks (CSV and printed form); timeline per check | CheckLifeCycleIT, StalePeriodTest, CheckLifeCycleDocumentsTest |
| 15.8 | Stale tagging generates a JEV held for approval | Checks > Life cycle and tags > Journal entry vouchers | CheckLifeCycleIT |
| 15.9 | Manual checks with multi-level approval | Check preparation and banking > Manual checks (Treasurer; Finance Head from 500,000; GM from 5,000,000) | CheckPreparationIT (all three levels) |
| 15.10 | Stale, cancelled and void, with journal entries | Life cycle and tags: JEVs, spoiled forms, voided after release | CheckLifeCycleIT, CheckLifeCycleGapsIT |
| 15.11 | Checks assigned to accounts by PCSO's rules | Check preparation and banking > Assignment rules | CheckPreparationIT |
| 15.12 | Released, reported as disbursed, on hand, available | Life cycle and tags > On hand and reported (report of checks disbursed, CSV and printed form) | CheckLifeCycleIT |
| 15.13 | Hard stop on insufficient funds, no override | Check preparation and banking > Funds available; refusals logged and audited | CheckPreparationIT, CheckPreparationRulesTest |
| 15.14 | Positive pay with multiple bank accounts | Check preparation and banking > Positive pay; simulated bank (local portal only) | CheckPreparationIT, OutboxIT |
| 15.15 | Configurable banking integration (files, API, bank interfaces) | Check preparation and banking > Bank interfaces | CheckPreparationIT, CheckPreparationRulesTest |
| 15.16 | Cash-flow forecast across periods and years | Cash position and forecast > Forecast (scenarios, baselines, actual vs forecast) | CashForecastScenariosIT, MultiYearCashForecastTest |
| 15.17 | Available automatically once the principal signatory signs | Checks (signing) | PayablesAndChecksIT, CheckLifeCycleIT |
| 15.18 | Concurrent preparers, locking, duplicate prevention | Check preparation and banking > Batch preparation (reservations, duplicate warnings) | CheckPreparationIT (concurrent threads) |
| 15.19 | Batch selection and printing | Check preparation and banking > Batch preparation, Printing (alignment offsets, reprint approval) | CheckPreparationIT |

## Combined test run (2026-12-11 19:35, profile check9, BUILD SUCCESS)

| Kind | Tests | Result |
|---|---|---|
| Unit | MultiYearCashForecastTest 4, CashPositionMathTest 4, StalePeriodTest 4, CheckPreparationRulesTest 10, CheckLifeCycleDocumentsTest 1 | 23/23 pass |
| Integration (SQL Server) | CashPositionIT 1, CashForecastScenariosIT 1, CheckLifeCycleIT 5, CheckLifeCycleGapsIT 4, CheckPreparationIT 10, PayablesAndChecksIT 13, OutboxIT 7, DocumentTemplatesIT 3, DemoDataIT 4 | 48/48 pass |

DemoDataIT loads the whole local-portal demo, including the TOR 15 areas: CashPositionForecastDemo,
CheckLifeCycleDemo, CheckPreparationDemo (with the simulated bank) and CheckLifeCycleGapsDemo.

## What the demo shows on the local portal

- A spoiled check, approved and pending forecast scenarios and a saved forecast baseline.
- Checks at every stage, stale checks with JEVs waiting for approval, on-hand tags, a report of checks disbursed.
- A check voided after release (approved) and one waiting; an ADA tagged paid by hand; an auto-debit matched from a
  bank statement, and one debit left to match.
- Demo assignment rules and a demo bank interface profile that sends positive pay to the simulated bank, which has
  acknowledged one file and flagged one altered check for the treasurer to decide.

## Limits stated plainly

- The simulated bank stands in for real banks; each bank's own file formats and onboarding are PCSO items (CL-031,
  CL-032, CL-062). It is switched off outside the local portal and tests.
- Printed forms are printed from the browser (print or save as PDF); there is no server-side PDF.
- Demo layouts and demo values are labelled "(demo)" until PCSO approves its own.
