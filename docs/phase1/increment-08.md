# Phase 3 · Increment 8: Penalties, letters, collections, employee receivables, forfeitures

**Date:** 2026-10-23 · **Scope:** the rest of accounts receivable (TOR 25.1.11, 25.1.17–25.1.19, 25.3, 25.4) and prize forfeitures (TOR 19.11). Also two fixes to earlier code (§2).
**Status:** built and tested on SQL Server 2025 (§3). Not yet built from AR:
- Float and Not-on-Us reports (TOR 25.1.10, CL-028).
- Ad hoc AR reports (TOR 25.1.15(3)).
- Penalty waivers and recurring penalties (CL-070).
- Emailing letters (CL-071).
- The HRIS employee master (CL-034).
- Accounting entries for forfeited prizes (CL-073).
- Recalculating a posted allocation (MP-8.1-10).

Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Penalties and fees | Rules come from one approved setting, `ar.penalty-rules`. Nothing is seeded.<br>• **Penalties (OVERDUE rules):** a grace period plus a fixed amount or a rate on the open amount. The AR accountant previews the penalties due on a date, then assesses them. Each rule is charged once per open sales receivable, never on penalties or fees.<br>• **Fees (MANUAL rules):** charged on request; a supervisor approves (`AR_FEE`).<br>Both become open receivables of the agent, so remittances pay them like sales. Postings: Dr receivable / Cr `AR_PENALTY/INCOME` or `AR_FEE/INCOME`, with the rule code as subtype. | TOR 25.1.11 · MP-8.3-03 · CL-070 |
| Dunning and demand letters | Templates are an approved setting, `ar.letter-templates`: subject and body with placeholders (debtor, amount due, oldest date, days, date, letter number), for agents or employees.<br>• **Dunning:** each debtor gets the notice for the age of their oldest debt (e.g. 30, 60 or 90 days), once per notice for the same debt.<br>• **Demand:** letters go to the debtors you select by criteria: amount owed, dates of the oldest debt, and org unit (area, region or branch).<br>Letters are drafted in a batch, reviewed (any letter can be discarded), and **released only after a supervisor authorizes** the batch (`AR_LETTER_RELEASE`). Each letter is numbered on release (`AR_LETTER`), its text is fixed, and it can be printed. | TOR 25.1.17–25.1.19, 25.4.2 · MP-8.3-04 · CL-071 |
| Collection cases | One open case per agent or employee. Activities are dated and are never edited or deleted: call, visit, letter, payment arrangement, **wage garnishment, bank garnishment, endorsement for legal action**. Each activity can carry a supporting document, which the documents module validates and scans. The case shows the letters released to the debtor.<br>Garnishment and legal endorsement are allowed only with `ar:collection:legal` (the new **Legal / Collection Officer** role and the AR Supervisor). A case under legal action can be closed only by them. | TOR 25.3.1 · MP-8.3-06, MP-8.3-08 |
| Employee receivables | Employees are recorded in AR (number, name, office, position, payee record in the supplier master) until the HRIS master is connected.<br>• **Cash advance:** numbered (`CASH_ADVANCE`) and submitted as a disbursement voucher to the employee, charged to the `CASH_ADVANCE/RECEIVABLE` account. It becomes outstanding when the voucher's check is released, and is cancelled if the voucher is withdrawn.<br>• **Liquidation:** expenses with receipt numbers, plus any cash refunded. It cannot exceed the unliquidated amount, and only one can await approval at a time. When approved (`AR_LIQUIDATION`), it charges the expenses to their budgets and posts Dr expenses and refund (`CASH_ADVANCE/REFUND`) / Cr advance.<br>• **Reports:** the employee's ledger, and a schedule of unliquidated advances with days overdue. Overdue advances feed the employee dunning letters. | TOR 25.4.1–25.4.3 · MP-8.3-07, MP-8.3-01 · CL-072 |
| Budget-exempt voucher accounts (AP) | A new approved setting, `ap.budget-exempt-accounts`: postable, non-control accounts that vouchers may charge without a budget line (e.g. advances to officers and employees). Exempt lines are skipped on approval, cancellation and payment, and the voucher preview shows them as "not budget-controlled". **Empty by default, so nothing changes until PCSO approves a list.** | TOR 13.9 · CL-072 |
| Forfeitures | Uploads **PRIZES** (reference, draw, game, tier, amount, branch) and **PRIZE_CLAIMS** (reference, claim date), each after a checker approves. A claim after the claim period is refused.<br>The forfeiture report as of a date lists prizes still unclaimed after the approved `rev.prize-claim-days`, with totals by game and what is still claimable. It is a report only (CL-073). | TOR 19.11 · MP-8.1-08 |
| UI | **Accounts receivable** page, new tabs: Penalties and fees (rules, preview, assess, fees), Letters (draft dunning or demand letters, review, submit, read and print), Collection cases (activities with documents; legal actions shown only to authorized users).<br>New **Employee receivables** page: cash advances and liquidation, employees with ledger, schedule.<br>**Revenue allocation** page: a Forfeitures tab. | MP §21 |
| Demo portal | Illustrative rules and templates (not PCSO's), a 45-day-old sale so penalties and dunning have data, an employee with a payee record, prizes (one past the demo claim period), and the new user **Yul Legal Officer**. | — |

**Not seeded (PCSO must approve before use):** `ar.penalty-rules`, `ar.letter-templates`, `ap.budget-exempt-accounts`, `rev.prize-claim-days`, the `CASH_ADVANCE` and `AR_LETTER` number series, and the AR_PENALTY / AR_FEE / CASH_ADVANCE posting rules.

## 2. Fixes to earlier code found while building

| Found | Fix |
|---|---|
| A setting with a **missing field** (e.g. no rounding) made the allocation-ratio, remittance-rule and withholding-tax parsers throw an internal error instead of saying what was wrong (`Set.of(...).contains(null)` throws). | Missing fields are now reported like any other problem. New regression tests in AllocationRulesTest, RemittanceSplitTest and WithholdingTaxesTest. |
| The shared setup of the AR integration tests lived in one test class. | Moved to `ArItBase`, used by both AR ITs. |

## 3. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: CollectionRulesTest 4; regression tests 3) | 112 | pass |
| SQL Server ITs from increments 1–7 | 96 | pass |
| **CollectionsAndEmployeesIT** (new), penalties, letters and collection case:<br>• Penalties previewed (2% after 30 days = 20.00), assessed, posted, and never charged twice.<br>• Fee approved and posted; a non-fee rule is refused as a fee.<br>• The ledger shows sales, penalty and fee.<br>• The 30-day dunning letter goes out once, numbered on release with the number filled in.<br>• Demand letters by amount and branch.<br>• Garnishment refused for the AR accountant and recorded by the legal officer, with a supporting document; legal endorsement; a legal case can be closed only by legal; a second open case is refused.<br>• Balances match journal lines. | 1 | pass |
| **CollectionsAndEmployeesIT** (new), cash advance:<br>• The voucher charges the budget-exempt advance account; the advance can't be liquidated while unpaid and is outstanding once its check is released.<br>• A liquidation over the advance is refused, and only one can await approval.<br>• An approved liquidation of 3,000 expenses plus a 500 refund posts correctly and uses 3,000 of the budget.<br>• The ledger and schedule are correct; once past its due date the employee gets the dunning letter.<br>• Balances match journal lines. | 1 | pass |
| **CollectionsAndEmployeesIT** (new), forfeitures: a prize unclaimed after 30 days is forfeited; a claimed prize and a still-claimable one are not; a claim after the period is refused. | 1 | pass |
| **Total** | **211** | **pass** |

Frontend: typecheck and 27 tests pass (new: legal actions offered only to authorized users, penalty rule wording, advance labels and liquidation total).

**Checked in the portal:**
- Penalties of ₱160 on AG-0002's 45-day-old ₱8,000 previewed and assessed.
- A dunning letter (30-day notice, ₱18,160) drafted, read, submitted by Wes, authorized by Xia, released as **LTR-2026-000001** with the number filled in.
- The forfeiture report shows the ₱5,000 prize forfeited and the ₱800 one still claimable.
- Cash advance **CA-2026-00001** created with its voucher pending.

Found in the portal: my demo letter templates were invalid JSON (raw line breaks). The approval check refused them as it should, and the demo data is fixed.

## 4. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Penalties | Once per receivable per rule; no recurrence, no waiver | CL-070 |
| Letters | Printed, not emailed; numbered on release; batch release authorization | CL-071 |
| Debt age | Agents: from the sales date; employees: from the liquidation date | CL-071 |
| Cash advance budget | Used at liquidation, not at grant; advance account budget-exempt by approved setting | CL-072 |
| Employee master | Kept in AR until HRIS integration | CL-034, CL-072 |
| Forfeitures | Report only; one claim period for all games | CL-073 |

## 5. Migrations

`V3_4__ar_collections_employees.sql`. Only test databases have seen it; from now on it is append-only.

## 6. Next

1. **Phase 4:** procurement (PR/PO feeding budget pre-commitment and commitment, three-way match for requests for payment), inventory, PPE.
2. Billing and e-invoicing (TOR 26).
3. Phase 1 leftovers: Entra sign-in test, Playwright E2E, serving the SPA from the backend, OpenAPI client, SCA, outbox relay.
