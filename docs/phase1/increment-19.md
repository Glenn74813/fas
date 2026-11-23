# Increment 19: Accomplishment report, cash payments, forecast and BIR 2307

**Date:** 2026-10-23 · **Scope:** PCSO's answers to CL-083 (2026-10-23):
- **Accomplishment report:** it covers journal entries, ledgers, financial statements, cash management, procurement, inventory and the other modules.
- **Cash disbursements:** they include petty cash and other cash payments.
- **BIR 2307:** PCSO supplied its template (`docs/2307.jpg`).
- **Expected receipts:** they are to be forecast.

**Status:** built and tested on SQL Server 2025 (§2). Not available yet:
- cancelling a cash payment;
- payees' ZIP codes and foreign addresses (not in the supplier master);
- receipts not yet billed in the forecast (e.g. expected sales);
- supplier confirmation letters, and the other BIR forms.

The open points are in CL-084. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Accomplishment report | A shared `MonthlyActivity` interface. Each module reports what it did in a period over its own records, and **Management reports** gathers them. The sections:<br>• **Journal entries and ledgers:** journals posted by type, journals awaiting approval at period end, accounts with postings, periods hard-closed.<br>• **Financial statements:** layouts approved, and layouts in force.<br>• **Cash management:** orders of payment, receipts issued and cancelled, deposits, fund transfers, petty cash, vouchers paid in cash.<br>• **Checks:** prepared, released, cancelled, tagged stale, and awaiting signature.<br>• **Accounts payable:** vouchers approved and paid, vouchers unpaid at period end, invoices matched.<br>• **Procurement:** purchase requests and orders approved, and orders awaiting delivery.<br>• **Inventory:** deliveries accepted, requisitions issued, stock documents by type, counts.<br>• **Property:** items registered, PAR/ICS issued, transfers, disposals, depreciation, counts.<br>• **Billing:** bills, payments, e-documents.<br>• **Receivables:** receivables raised, remittances, write-offs, cash advances, liquidations.<br>• **Budget:** amendments.<br>Periods: month, quarter, semester, year or any dates (up to a year), all funds or one. Printable. It replaces the checks-only version of Increment 18. | TOR 10.1.14(1) |
| Payment claim | Each voucher records how it is being paid (check or cash) and under which reference. Preparing a check claims it, and cancelling the check releases it. A voucher can therefore never be paid twice, and one with a payment under way cannot be cancelled. Existing checks were claimed by the migration. | TOR 15.1 |
| Vouchers paid in cash | The disbursing officer pays an approved voucher from the fund's cash on hand, recording the date and who received the cash:<br>• it posts Dr the voucher's payable account (supplier subledger) / Cr `CASH_DISBURSEMENT/CASH`;<br>• the cash on hand must cover it;<br>• the voucher is then paid, and its budget moves to disbursed.<br>A **Pay in cash** button sits on *To prepare*. | TOR 10.1.14(13) |
| Cash disbursements | The **Cash Disbursement Record** and the **Report of Cash Disbursed** now cover petty cash and vouchers paid in cash, each "book" (petty cash fund or cash account) with its running total. | TOR 10.1.14(5), (13) |
| Cash-flow forecast | A shared `CashForecastSource` interface, through which modules offer their open items:<br>• **Receipts:** open orders of payment, unpaid balances of bills by due date, agents' open receivables.<br>• **Payments:** approved vouchers whose payment has not started. A prepared check has already reduced the bank balance.<br>Per fund, from the book balance of its open bank accounts, by week or month for 1–26 periods. It shows opening, receipts, payments and closing per period, what falls later, and the first period that runs short. Overdue items fall in the first period. | MP-6.2-10 |
| BIR Form 2307 | Laid out as PCSO's template (BIR Form No. 2307, September 2005 ENCS), one certificate per payee and quarter:<br>• **Part I:** the payee from the supplier master (TIN in its groups, name, address), and the payor from PCSO's `ap.withholding-agent`.<br>• **Part II:** per ATC, the income payments of each month of the quarter, their total and the tax withheld. Expanded withholding and money payments subject to withholding of business tax are kept apart.<br>• The signatory's name, TIN and title.<br>The list of payees per quarter comes with the certificate, ready to print. A tax-table entry can now carry its `atc` and form `section`, and the table is checked before approval. | MP-7.2-10, TOR 11.7 |
| UI | **Management reports** (accomplishment report and forecast); **BIR 2307** tab on Accounts payable; **Pay in cash** on the checks' *To prepare* tab. | MP §21 |
| Demo portal | • A cash-on-hand account with ₱20,000.<br>• PCSO as a demo withholding agent, with a demo ATC.<br>• A third approved voucher (courier services) to pay in cash. | — |

**Permissions and roles:**
- `cash:payment:disburse` for the disbursing officer, who also gets `ap:dv:read` (to see the vouchers) and `cash:report:read`;
- `rpt:accomplishment:read` for the chief accountant, controller, auditor, treasurer and accountant.

**Not seeded:** the `CASH_DISBURSEMENT/CASH` posting rules, `ap.withholding-agent`, and the ATC and section of each tax.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring. New:<br>• Bir2307Test (3): TIN groups, quarters, the agent and tax-table checks;<br>• CashFlowForecastTest (1): weekly and monthly periods. | 143 | pass |
| SQL Server ITs from increments 1–18 (the checks-only accomplishment assertions removed) | 153 | pass |
| **PayablesAndChecksIT** (new), vouchers paid in cash:<br>• a blank recipient and a user without the right are refused;<br>• paid in cash: the voucher is paid, the AP control account is cleared and the budget is disbursed;<br>• it can then be neither paid by check nor paid again;<br>• the Cash Disbursement Record shows it;<br>• a voucher with a prepared check can be neither paid in cash nor cancelled; once the check is cancelled it can be paid in cash;<br>• a payment larger than the cash on hand is refused;<br>• the forecast lists the unpaid voucher as a payment and not the paid ones. | 1 | pass |
| **PayablesAndChecksIT** (new), BIR 2307:<br>• payee and payor with TINs in their groups;<br>• ITW1 under expanded withholding, with 3,000 in this month of the quarter and 30 withheld;<br>• the payee is in the quarter's list;<br>• quarter 5 is refused. | 1 | pass |
| **ManagementReportsIT** (new), accomplishment report:<br>• all eleven sections, in order;<br>• two system journals of March 2197 (500), on 2 accounts;<br>• nothing else counted in that month;<br>• the fund filter applies;<br>• an inverted range, a range over a year and a user without the right are refused. | 1 | pass |
| **Total** | **299** | **pass** |

Frontend: typecheck and 46 tests pass (new: the report periods). The API contract covers 321 spec paths.

E2E (14 tests, all passing; run against a fresh demo portal on :8182). New:
1. Sam pays the courier voucher in cash.
2. Uma sees it in the Cash Disbursement Record ("Cash on hand 1-16").
3. Carla's accomplishment report shows every section and the payment, and the forecast tab shows the Operating fund.
4. Olga opens the demo supplier's BIR 2307, with the demo agent and the ATC.

The checks test now picks its two vouchers by amount.

**Found while testing:**
- The disbursing officer could not see vouchers (`ap:dv:read` missing); it is granted.
- A test wrongly expected "awaiting at the end of the period" items to be zero; they rightly include earlier documents still open.
- Killing a process with `pkill -f` and a pattern matched the shell running the command; processes are now stopped by port.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Accomplishment items | Counts and amounts each module reports; no targets | CL-084 (f) |
| Cash payments | Any approved voucher, against the cash-on-hand balance; no cancellation | CL-084 (d) |
| 2307 dates | Voucher date in the quarter, for approved vouchers | CL-084 (b) |
| 2307 version | The September 2005 template PCSO supplied | CL-084 (a) |
| Forecast | Open documents only | CL-084 (e) |

## 4. Migrations

`V4_9__payments_activity.sql`:
- the voucher payment claim (`payment_method`, `payment_ref`), with existing checks claimed;
- `cash.cash_payment`;
- the permissions `cash:payment:disburse` and `rpt:accomplishment:read`, and the disbursing officer's added permissions;
- the setting `ap.withholding-agent`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Error and transaction logs (TOR 27.4), and security hardening.
2. The remaining AP items: Requests for Payment, prepaid and accrued schedules, late-delivery penalties, and supplier confirmation letters once their format is supplied.
3. A reconciliation pass over the register.
