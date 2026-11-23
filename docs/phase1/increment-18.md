# Phase 2 · Increment 18: Treasury reports and batch checks

**Date:** 2026-10-23 · **Scope:**
- the remaining cash-management reports of TOR 10.1.14;
- the check monitoring of TOR 15.1, 15.4 and 15.7;
- the payment register;
- batch check preparation;
- a check of the register against the code for the check items built in Increment 5.

**Status:** built and tested on SQL Server 2025 (§2). Not available yet:
- supplier confirmation letters and BIR 2307 certificates (formats needed);
- cash-flow forecasting (MP-6.2-10);
- Positive Pay with a bank's format (CL-031).

The open points are in CL-083. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Batch checks | On *To prepare*, several approved vouchers of one fund can be chosen and paid from one bank account in one step. They get consecutive check numbers in the order chosen.<br>All or nothing: if one voucher cannot be paid (it already has a check, or funds are short), none is prepared and no number is used. Duplicate vouchers are refused. | MP-6.2-04 |
| Check Disbursement Record | Per bank account and period: checks in date and number order, with DV, payee, nature of payment, amount and cumulative total. Cancelled checks are shown but not added. | TOR 10.1.14(14) |
| Checks disbursed / payment register | Checks released in the period (by Manila date), with each voucher's gross, taxes withheld and net, payee, particulars and who received the check; by bank account or fund. | TOR 10.1.14(4) · MP-7.2-10 |
| Not yet available for release | Prepared or partly signed checks, the signature each awaits, days since preparation, and the preparer. | TOR 10.1.14(8) |
| Time monitoring | For checks prepared in a period, per preparer: number and amount, plus average hours<br>• from voucher approval to check;<br>• from check to fully signed;<br>• from signed to released;<br>and the checks not yet released. | TOR 10.1.14(10) |
| Stale monitoring | As of a date:<br>• released checks not presented after PCSO's `checks.stale-after-days`, due for tagging;<br>• checks tagged or awaiting approval as stale.<br>It warns when the period is not approved. | TOR 15.7 |
| Checks per fund | Issued, released, cancelled and tagged stale in the period, and released checks outstanding at period end, per fund. | TOR 15.4 |
| Cash requirement | Approved vouchers awaiting payment per fund, against the book balance of the fund's open bank accounts, with any shortfall. A voucher whose check is already prepared is listed but not counted, since its check already reduced the balance. | TOR 15.1 |
| Monthly accomplishment | For a month and fund:<br>• checks prepared, released, cancelled, tagged stale, and awaiting signature at month end;<br>• official receipts issued and cancelled;<br>• deposits;<br>• petty cash vouchers.<br>The receipts, deposits and petty cash come through the new published `CashActivity`. | TOR 10.1.14(1) |
| Cash disbursements | **Cash Disbursement Record**: petty cash vouchers in date order per petty cash fund, with a running total.<br>**Report of Cash Disbursed**: totals by petty cash fund and account. | TOR 10.1.14(5), (13) |
| APIs | `DisbursementApi` exposes each voucher's date, particulars, gross, tax and approval time, and the approved unpaid vouchers. `BankAccountDirectory.all()` lists the bank accounts. `CashActivity` is new in cash management. | — |
| UI | **Checks** gets a *Reports* tab with the eight reports (print from the browser), and the batch selection on *To prepare*. **Petty cash** gets the two cash disbursement reports. | MP §21 |
| Demo portal | Two approved demo vouchers waiting for checks. | — |

**Rows checked against the code and noted** (built in Increment 5, never recorded in the register):
- TOR 15.5: each voucher is tagged paid when its check is released;
- TOR 15.8: a stale check is tagged through approval, and only then is it posted;
- TOR 15.11: check postings take their accounts from the bank account and the posting rules;
- TOR 15.17: a check is available once both signatures are in.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 139 | pass |
| SQL Server ITs from increments 1–17. The petty cash test now also checks the Cash Disbursement Record (1,200 then 2,000 cumulative) and the Report of Cash Disbursed (2 vouchers, 2,000). | 151 | pass |
| **PayablesAndChecksIT** (new), batch:<br>• two vouchers get 000001 and 000002 for 1,110 and 2,220;<br>• a batch that includes a voucher already paid by check prepares nothing and uses no number, so the next check is 000003;<br>• duplicates are refused, and so is a user without check rights. | 1 | pass |
| **PayablesAndChecksIT** (new), reports:<br>• not yet available: 000002, both signatures awaited;<br>• Check Disbursement Record: 1,110 → 3,330 cumulative, with the voucher's particulars;<br>• payment register: gross 1,120, tax 10, net 1,110, received by the representative, released today;<br>• per preparer: hours computed;<br>• per fund: issued, released, outstanding;<br>• cash requirement: the unpaid voucher counted (3,330), the one with a prepared check listed and flagged, the paid one absent;<br>• stale: 180-day period read, today's check not due;<br>• the monthly accomplishment;<br>• a user without check rights is refused. | 1 | pass |
| **Total** | **292** | **pass** |

Frontend: typecheck and 45 tests pass; the API contract covers 317 spec paths.

E2E (`npm run e2e`, cold start): **12 pass**. New:
1. Pia sees the demo vouchers in the cash requirement.
2. She selects both and prepares them as checks 0001001 and 0001002.
3. They then appear as not yet available (both signatures awaited) and in the Check Disbursement Record.

**Found while testing:** after a batch, the vouchers list refreshed and the dialog's title fell to "Prepare 0 checks". The dialog now keeps the vouchers it was opened with.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Monthly accomplishment | Counts and amounts of checks, receipts, deposits and petty cash | Form to confirm (CL-083) |
| Cash disbursements | Petty cash vouchers | Other cash payments to confirm (CL-083) |
| Payment register | Released checks with voucher gross, tax and net | Letters and BIR 2307 need formats |
| Cash requirement | Approved vouchers against bank book balances; no projection of receipts | Forecasting, MP-6.2-10 |
| Release dates | Business dates in Manila from the UTC release time | — |

## 4. Migrations

None. The reports read existing tables.

## 5. Next

1. Error and transaction logs (TOR 27.4), and security hardening (masking, database roles, rate limiting).
2. The remaining AP items: Requests for Payment, prepaid and accrued schedules, and late-delivery penalties.
3. A reconciliation pass over the register for the other modules.
