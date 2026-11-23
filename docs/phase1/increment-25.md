# Increment 25: Billing statements: recurring bills, penalties, corrections and statements of account

**Date:** 2026-10-26 · **Scope:** the unbuilt parts of TOR 16:
- recurring bills, internal customers, and adjusting penalties and fees (16.1);
- statements of account (16.2);
- consolidated statements (16.3);
- reprinting after corrections (16.4);
- a flexible text area (16.5).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet:
- payment gateways (TOR 26.6, blocked on the provider);
- credit and debit notes for e-invoiced bills (CL-090 (d)).

The open points are in CL-090. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Recurring bills | A schedule raises a bill every month, quarter, half-year or year from its lines, particulars and narrative, either as a draft to review or finalized at once. Each period is billed once:<br>• missed periods are caught up, at most 24 at a time;<br>• a schedule can be paused, resumed or ended, and stops after its end date;<br>• a daily job raises the due bills under each owner's own permissions, and **Raise due bills now** does it on demand. | TOR 16.1 |
| Internal customers | A PCSO office can be billed as an internal customer. | TOR 16.1 |
| Grouped accounts | A customer's accounts are grouped under it, one level deep, and its statement consolidates them with a total per account. | TOR 16.3 |
| Late-payment penalties | The approved `bill.late-payment-penalty` gives a rate per month or part of a month on the unpaid principal, after grace days. For each overdue bill, the system computes the penalty less what has already been billed. The officer can adjust the amount with a reason and raises a penalty bill linked to the overdue one; the bill's narrative records the computation. | TOR 16.1 |
| Corrections | A finalized, unpaid bill is corrected by a replacement draft with the same lines, while its cancellation goes for approval. The replacement can be finalized only once the original is cancelled. Each bill shows its history (the bill it replaced, or the bill that replaced it), so the corrected bill can be reprinted. | TOR 16.4 |
| Narrative | Each bill can carry up to 4,000 characters describing the services. Corrections and recurring bills keep it. | TOR 16.5 |
| Statements of account | Statements are available for:<br>• one customer, with its accounts;<br>• a range of customer numbers;<br>• the customers billed by one office;<br>• delinquent accounts overdue at least a given number of days.<br>Each shows the open bills with days overdue, the payments of the last 90 days, and the balance split into overdue and current. Employees' overdue unliquidated cash advances get their own statement in receivables. | TOR 16.2 |
| UI | New tabs on **Billing**: **Statements of account** (with internal customers and accounts), **Recurring bills** and **Late-payment penalties**. The bill window gains the narrative, **Correct** and the bill's history. | MP §21 |
| Demo portal | • A late-payment rule of 2% a month after 5 days.<br>• An overdue canteen rent bill of ₱15,000, due 60 days ago.<br>• A monthly recurring rent schedule. | — |

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–24 | 173 | pass |
| **BillingIT** (new tests):<br>• **recurring:** a monthly schedule started two months ago raises and finalizes three bills, each with the narrative and due 15 days later, and none on a second run; a bad revenue code is refused; a paused schedule raises none;<br>• **penalties:** a bill 60 days late is 2 months late, so 400.00 is computed; an adjusted 300.00 needs a reason; once billed, 100.00 is left; a bill within its grace period is not penalized;<br>• **corrections:** the correction keeps the narrative and is refused until the cancellation is approved; then it is finalized under a new number, and the history reads replaced, this bill, replacement;<br>• **statements:** an internal customer and a grouped account (groups are one level deep); the consolidated statement gives 3,500.00 with 1,000.00 overdue by 35 days; the delinquent range and the office statements are correct. | 4 | pass |
| **CollectionsAndEmployeesIT**: the overdue cash-advance statement of the employee, 1,500.00 five days late. | (in an existing test) | pass |
| **Total** | **320** | **pass** |

Frontend: typecheck and 54 tests pass. The API contract covers 373 spec paths.

E2E: 22 tests, all passing. New: Bea raises the ₱600 penalty on the demo's overdue rent, prints the customer's statement (₱15,000 overdue), and sees the monthly schedule.

**Found while testing:** the demo setup looked a customer up without acting as the billing officer. The portal failed to start, which is how the error showed.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Penalty | Per month or part of a month on the unpaid principal, net of earlier penalty bills | CL-090 (a) |
| Waivers | A smaller penalty bill with a reason, or cancellation with approval | CL-090 (b) |
| Corrections | A replacement bill, after the original's approved cancellation | CL-090 (d) |
| "Range of accounts within a department" | Read as the customers billed by one office | CL-090 (e) |

## 4. Migrations

`V5_4__billing_statements.sql`:
- the customer type `INTERNAL`, with its office, and the parent customer;
- the bill's narrative and its links (replaces, penalty of, recurring);
- the recurring schedules;
- the setting `bill.late-payment-penalty`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Multi-branch accounting, inter-branch reconciliation and consolidation (TOR 6.8, 6.9).
2. Multi-currency and exchange rates (TOR 1.14, 2.1.14).
3. A reconciliation pass over the register.
