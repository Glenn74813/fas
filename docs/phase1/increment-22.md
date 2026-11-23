# Increment 22: Budget preparation, utilization reports and the APP comparison

**Date:** 2026-10-26 · **Scope:** the unbuilt parts of the TOR's budget module:
- budget preparation by month, year or percentage (TOR 21.1, 21.7);
- five years per account (TOR 21.2);
- the comparison of actual procurement with the annual procurement plan (TOR 21.3);
- revenue monitoring (TOR 21.5);
- the utilization reports (TOR 21.6).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet:
- accruals moving the budget (TOR 21.8);
- the prescribed APP and PPMP formats (CL-071);
- the Printing Cost Fund of TOR 21.6, which is not among the TOR's funds (CL-087).

The open points are in CL-087. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Budget preparation | The budget officer proposes the year's budget, with its basis (e.g. the approved sales projection), as lines of planned expenditure and planned revenue per account, office and fund. Each line is phased over the twelve months:<br>• evenly;<br>• by percentage (twelve percentages adding up to 100);<br>• by monthly amount.<br>December takes the rounding. The budget approver approves the proposal:<br>• each expenditure becomes an original budget line with its monthly allotment, under budget control from then on;<br>• each revenue line becomes the revenue budget.<br>An account already budgeted for the year, fund and office is changed by an amendment, not by another proposal. If any line fails at approval, the approval rolls back. | TOR 21.1, 21.7 |
| Utilization | One report over any month range, from the budget ledger:<br>• the allotment of the months: the approved phasing, or the annual budget spread evenly for uploaded lines, plus amendments in the month they took effect;<br>• obligations (committed, incurred or paid), utilization (incurred or paid) and disbursements;<br>• utilization to date, the balance and the utilization rate.<br>It can be grouped by fund, office, account and expense class. | TOR 21.5, 21.6 |
| TOR 21.6 reports | Presets of that report, all printable:<br>• Monthly Budget Utilization;<br>• Cumulative Budget Utilization;<br>• Registry of Budget Utilization by PS, MOOE and CO;<br>• Budget Monitoring per item of MOOE and CO;<br>• the comparative report across funds;<br>• ad hoc reports (any grouping and month range).<br>The expense classes come from the approved `bud.expense-classes` (account code prefixes; the longest match wins). | TOR 21.6(1)–(6) |
| Revenue | The revenue budget of the months against the income posted, with the variance and the year to date. | TOR 21.5 |
| Five years | Per fund and account: the budget and the amount utilized in each of the three years before, the year and the next. | TOR 21.2 |
| APP vs actual procurement | The annual procurement plan is uploaded per year, fund, office and item (estimated cost, quantity, mode, schedule) and approved by the budget approver. It is compared with what approved purchase orders of the year ordered, by fund, the office charged and the item code. Each item is within plan, over plan or not yet procured, and purchases not in the plan are listed apart. | TOR 21.3 |
| UI | Three new tabs on **Budget**:<br>• **Preparation:** proposals, the editor with the twelve months, submission;<br>• **Reports:** utilization presets, revenue, five years;<br>• **APP vs actual**. | MP §21 |
| Demo portal | • Expense classes.<br>• An approved proposal: ₱12M of sales and ₱600,000 of agents' deductions, evenly.<br>• A two-item annual procurement plan. | — |

**Permissions:**
- the budget officer and the procurement officer: `proc:app:manage`, for uploading the APP;
- the budget officer and approver: `org:unit:read` and `acct:coa:read`, to prepare the budget;
- proposals use `bud:budget:manage` and `bud:budget:approve`;
- the reports need `bud:budget:read`; the APP comparison needs `proc:read` or `bud:budget:read`.

**Design notes:**
- The APP lives in the procurement module, because procurement already depends on budget control.
- Revenue actuals come from a new `LedgerApi.activity` (posted movement per account, fund, office and month).

**Not seeded:** `bud.expense-classes`.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–21 | 167 | pass |
| **BudgetPlanningIT** (new), FY 2192–2193:<br>• **phasing:** 1,000 evenly is 83.33 a month and 83.37 in December; by percentage it follows the shares;<br>• **validation:** a revenue line on an expense account, percentages not adding up to 100, and a repeated account are refused; so is a user without the right, and only the preparer submits;<br>• **approval:** a proposal of three expenditures (monthly, percentage, even) and a revenue line becomes budget lines with their months, and the same account cannot be proposed again;<br>• **utilization:** supplies ordered in March, delivered in April and paid in May. The April report shows 1,000 utilized and no allotment (the phasing is January and December); January to May shows 1,200 allotted, 1,000 obligated, utilized and disbursed, 41.67%;<br>• **groupings:** the registry by class, monitoring of MOOE and CO without PS, and ad hoc by office;<br>• **revenue:** a February sale of 9,000 against 10,000 budgeted is a variance of −1,000;<br>• **five years:** shows FY 2192 and 2193;<br>• **rejection:** a rejected proposal creates no budget. | 3 | pass |
| **ThreeWayMatchIT** (new test), APP vs actual:<br>• 100 pens ordered against a plan of 80 for 900 are over plan by 100;<br>• the bond paper is not yet procured;<br>• a repair service not in the plan is listed apart. | 1 | pass |
| **Total** | **314** | **pass** |

Frontend: typecheck and 50 tests pass (new: the report queries and proposal lines). The API contract covers 350 spec paths.

E2E: 19 tests, all passing. New: Ella proposes a revenue budget, Fe approves it from her tasks, and Ella sees it in the revenue report, MOOE in the registry, and the laptops in the APP comparison.

**Found while testing:** `PERCENT` is a reserved word in T-SQL, so the column is `share_percent`.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Utilization | Incurred or paid; obligations add the committed amounts | CL-087 (c) |
| Expense classes | By account code prefix, as PCSO approves them | CL-087 (a) |
| Approval | One step by the budget approver | CL-087 (d) |
| APP matching | By fund, office and item code; account when a line has no item | CL-087 (f) |

## 4. Migrations

`V5_2__budget_preparation.sql`:
- budget proposals, their lines and months;
- the monthly allotments of budget lines;
- the revenue budget and its months;
- the annual procurement plan (`procurement.app_item`);
- the permission `proc:app:manage`;
- the workflows `BUDGET_PROPOSAL` and `IMPORT_APP_ITEMS`;
- the setting `bud.expense-classes`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. The remaining property forms and reports (TOR 22.9.1).
2. Inventory valuation and ad hoc reports, and the remaining billing items.
3. A reconciliation pass over the register.
