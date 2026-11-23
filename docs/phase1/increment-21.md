# Increment 21: Requests for Payment, prepaid and accrued schedules, late-delivery penalties

**Date:** 2026-10-26 · **Scope:** the remaining unblocked accounts payable items (increment-20.md §5):
- Requests for Payment with computed amounts and scanned documents (TOR 13.1, 13.2, 13.5);
- schedules of prepaid and accrued expenses (TOR 13.8(3));
- penalties on late delivery (TOR 13.13, 13.14).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet:
- barcode scanning of source documents;
- the transmittal slip (TOR 13.15);
- supplier confirmation letters (TOR 14.3), which wait for PCSO's format.

The open points are in CL-086. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Requests for Payment | An office prepares a request: payee, fund and office, purpose, charges and the supplier's billings. Each charge has its amount as computed and how it was computed (e.g. "3 days x 1,500"). The flow:<br>• the scanned supporting documents are attached; at least one is required to submit;<br>• on submission the request is numbered per fund, then the Department Manager approves it;<br>• the AP clerk prepares a draft voucher from it, with its charges, computations and billings, and submits it through the usual voucher approval;<br>• if that voucher is cancelled or rejected, the request can be vouchered again.<br>Requesters see their own requests; AP, the Department Manager, the Chief Accountant and auditors see all of them. | TOR 13.1, 13.5 |
| From a purchase order | A request can start from a PO's lines: each line's accepted quantity (or what was ordered, if nothing is accepted yet) at the PO price, with the computation filled in. | TOR 13.2 |
| Prepaid and accrued schedules | The accountant prepares a schedule (an amount over 1–120 months, the last month taking the rounding), and the Chief Accountant approves it. Each month's entry posts on the month's last day, once the month has ended, by a daily job or on demand, and only once:<br>• **prepaid:** Dr expense / Cr prepaid asset;<br>• **accrued:** Dr expense / Cr accrued liability.<br>An entry for a closed period waits and is reported (to the error log as a warning when the job runs it). Accruals are settled by approved vouchers charged to the accrued liability. The schedule report gives, as of any date:<br>• per schedule: what is recognized, still to recognize and settled, and the balance;<br>• the totals: unexpired prepayments and accrued expenses still unpaid. | TOR 13.8(3) |
| Late-delivery penalties | The approved rule `ap.late-delivery-penalty` (rate per day, grace days, cap as a share of the PO total) applies to an approved, matched invoice. The flow:<br>• for each delivery it pays, the system computes the days late against the PO's expected delivery, and the penalty;<br>• the AP clerk sets the final amount, with a reason if it differs, and the Department Manager approves it;<br>• until then the invoice's voucher is refused;<br>• the voucher then withholds the penalty from what is paid and credits the penalty income account (`AP_VOUCHER / PENALTY` posting rule).<br>Without an approved rule, nothing is computed. | TOR 13.13, 13.14 |
| UI | • **Payment requests:** list, editor and detail with documents, submit, prepare voucher.<br>• **Prepaid and accrued:** both schedules as of a date, a new schedule, its months, settlements, and posting of ended months.<br>• A **penalty** panel on the approved invoice.<br>• Tasks link to the new documents. | MP §21 |
| Demo portal | • The Request for Payment number series.<br>• A year's fire insurance of ₱12,000 paid in advance, expensed from January. | — |

**Permissions:**
- `ap:rfp:create`: the requisitioner and the AP clerk;
- `ap:rfp:read`: the AP clerk, the Department Manager, the Chief Accountant and the auditor;
- `ap:rfp:approve`, `ap:penalty:approve`: the Department Manager;
- `ap:schedule:manage`: the accountant;
- `ap:schedule:approve`: the Chief Accountant;
- `ap:schedule:read`: the accountant, the Chief Accountant, the controller, the AP clerk and the auditor;
- the requisitioner also gets `org:unit:read`, `acct:coa:read` and `sup:supplier:read`, to fill in a request.

**Not seeded:** `ap.late-delivery-penalty`, the `AP_VOUCHER / PENALTY` posting rule and the `PAYMENT_REQUEST` number series.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–20 | 162 | pass |
| **ThreeWayMatchIT** (new test): a PO due ten days before its delivery, under a rule of 0.1% a day after two days' grace:<br>• the penalty is 8.00, against a cap of 100.00;<br>• the voucher is refused while the penalty is undecided and while it awaits approval;<br>• a final amount that differs needs a reason;<br>• the clerk cannot approve it;<br>• once approved, the voucher withholds 5.00 and the penalty income account is credited 5.00;<br>• a Request for Payment starts from the PO's lines. | 1 | pass |
| **PaymentRequestsAndSchedulesIT** (new):<br>• **requests:** computed amounts are encoded; billings must match the charges; documents are required; only the requester submits; others' requests are hidden; it is numbered per fund; once approved the draft voucher carries charges, computation and billings; it cannot be vouchered twice; a cancelled voucher frees it;<br>• **rejection:** a rejected request keeps its number and reason;<br>• **monthly split:** 1,000 over 3 months is 333.33, 333.33, 333.34;<br>• **schedules:** the wrong account kind and a user without the right are refused; nothing posts before approval; at the end of March 2194 five months post (900.00), once only, on each month's last day; the GL and the report agree; the accrual is settled by an approved voucher charged to the accrued liability, an over-settlement is refused, and a prepaid schedule is not settled. | 4 | pass |
| **Total** | **310** | **pass** |

Frontend: typecheck and 48 tests pass (new: the request body). The API contract covers 342 spec paths.

E2E (18 tests, all passing; run against a fresh demo portal on :8182). New:
1. Ria requests a payment and attaches the statement of account; Dina approves it from her tasks; Olga prepares the voucher and opens the draft.
2. Ben sees the prepaid insurance with its 12 months.

**Found while testing:**
- The attachment policy depended on the request service, which needs the attachment service: a bean cycle. The policy now reads the request itself.
- The voucher's database check `net = gross - tax` did not allow a penalty; it now reads `net = gross - tax - penalty`.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Penalty basis | The value of each late delivery × days late × rate, capped as a share of the PO | CL-086 (a) |
| Requests | At least one document; approved by the Department Manager; budget checked on the voucher | CL-086 (b), (c) |
| Accruals | Recognized monthly and settled by vouchers, not reversed | CL-086 (d) |

## 4. Migrations

`V5_1__payment_requests_schedules_penalties.sql`:
- Requests for Payment, with their lines, billings and documents;
- the expense schedules, with their months and settlements;
- the delivery penalties;
- the voucher's `penalty_amount` and `penalty_account`, and the widened net check;
- the permissions and the workflows `AP_RFP`, `AP_SCHEDULE` and `AP_PENALTY`;
- the setting `ap.late-delivery-penalty`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Budget preparation (TOR 21.1, 21.2, 21.3, 21.6): annual preparation and allocation, multi-year view, APP vs actual, utilization reports.
2. The remaining property forms and reports (TOR 22.9.1).
3. A reconciliation pass over the register.
