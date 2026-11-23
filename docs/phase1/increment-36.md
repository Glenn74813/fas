# Increment 36: GL variance report and ad hoc reports

**Date:** 2026-10-27 · **Scope:** the management variance report on the general ledger (MP 5.6-20; TOR 7.3), and ad hoc reports on posted journal lines, disbursement vouchers and agents' receivables (MP 5.6-21; TOR 6.2, 6.11, 13.8(5), 25.1.15(3)). This is item 6 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-101. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Variance report | **Ledgers › Variance** shows each account for a period beside a comparison period, with the change in pesos and per cent.<br>• **Compared with:** the period before (whole months shift by their number of months, other ranges by their number of days), the same dates a year earlier, or dates the user chooses.<br>• **Compares:** movements in each period, or balances at each period end (income and expense from the start of their fiscal year).<br>• **Amounts:** shown on each account's normal side, so a rise is positive. A figure that was zero has no per cent and shows as new.<br>• **Flags:** the user enters an amount, a per cent or both; a change that reaches them is flagged (with neither, nothing is), and the report can show flagged rows only.<br>• **Filters and totals:** fund, account type, and one account with everything below it in the chart. Totals are given per account type.<br>Year-end closing journals are left out, so closed income and expense still compare. The monthly account trend is unchanged. | MP 5.6-20 |
| Ad hoc reports | **Budget and reports › Ad hoc reports.** A user picks a set of records, then:<br>• **Columns:** each shown as it is, or summarised (total, average, lowest or highest, count). The columns without a summary group the report. Dates can be grouped by day, month, quarter or year.<br>• **Filters:** fit to each kind of field (is, is one of, contains, starts with, between, on or after, more than, is blank …).<br>• **Period, sort and totals:** a period of up to five years, sorting by clicking a column heading, and totals of the summed and listed amounts.<br>• **Limits:** up to 5,000 rows on screen and 50,000 in a CSV export. The export opens in spreadsheets with accents and the peso sign intact, and text that would run as a formula is defused.<br>• **Records so far:** posted journal lines (GL), disbursement vouchers (AP) and agents' receivables (AR).<br>A module adds its records through the shared `AdHocDataset` interface, describing its fields and their fixed SQL. The builder writes the query only from those descriptions, so field names never come from a request and every value is a bound parameter. | MP 5.6-21, TOR 6.2, 6.11, 13.8(5), 25.1.15(3) |
| Access | A report needs `rpt:adhoc:run` (accountants, the chief accountant, controller, auditor, treasurer, AP and AR staff) and the records' own read permission: GL lines need `acct:report:read`, vouchers `ap:dv:read`, receivables `ar:agent:read`. The variance report needs `acct:report:read`. Exports are recorded in the audit trail. | MP 5.6-21 |
| Saved reports | A report's definition can be saved under a name, without its period; the period is chosen each time it is run.<br>• Each save is kept as a version, and **History** reopens any version.<br>• Only the owner changes or removes a report; removed reports keep their versions on record.<br>• Holders of `rpt:adhoc:share` (chief accountant, controller, AP and AR heads) may share a report. A shared report appears only to users who may read its records. | MP 5.6-21 |
| Read views | Two published read views, `org.v_unit` (office code and current name) and `sup.v_supplier` (supplier code, name and TIN), so the datasets show office and supplier names without joining another module's tables (D §1). | — |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 157 | pass |
| of which new: **AdHocQueryTest**:<br>• a listing and a summary with month buckets compile to the expected SQL;<br>• an injection attempt in a filter value stays a bound parameter;<br>• `LIKE` wildcards are escaped;<br>• unknown fields, operators, summaries, buckets and sorts, bad dates, missing range values and over-long periods are refused;<br>• spreadsheet formulas in exported text are defused.<br>**VarianceReportTest**: the prior period and prior year (including 29 February), chosen dates, and the per cent of the comparison figure (none from zero). | 7 | pass |
| SQL Server ITs from increments 1–35 | 189 | pass |
| **AdHocReportsIT** (new), on three synthetic journals:<br>• totals and counts by account, and net by month;<br>• a filtered listing sorted by amount with its total, and a typed `%` matched literally;<br>• every field of all three datasets queries;<br>• an AR accountant sees only receivables and is refused GL lines;<br>• saved reports: versions, sharing, owner-only changes and removal;<br>• the CSV export, with a defused formula, and its audit record. | 5 | pass |
| **VarianceIT** (new), two synthetic years:<br>• March against March of the prior year: sales +20 %, travel +200 %;<br>• the prior period is February, and travel shows as new;<br>• thresholds of ₱150 and 50 % flag travel only;<br>• the expense parent with its two children, totalled;<br>• balances: cash carried from the prior year, revenue from the start of each fiscal year;<br>• bad requests and a missing permission are refused. | 5 | pass |
| **Total** | **356** | **pass** |

Frontend: typecheck and 68 tests pass, including the builder's rules (summaries per kind of field, keeping the sort on its column when columns move, list values split on commas). The API contract covers 418 spec paths.

E2E: 35 tests, all passing. New:
- Ben filters journal lines on "opening balance" (total ₱1,000,000.00), summarises the debits by fund, and saves the report as version 1;
- Ben compares this month with the same month last year on the Variance tab.

## 3. Migrations

`V6_4__adhoc_reports.sql` adds:
- the read views `org.v_unit` and `sup.v_supplier`;
- `rpt.adhoc_report` and `rpt.adhoc_report_version`;
- the permissions `rpt:adhoc:run` and `rpt:adhoc:share`, with their role grants.

Only test databases have seen it; from now on it is append-only.

## 4. Next

The gap list continues with item 7: one versioned template registry (TOR 1.22, MP 13.1-03), and user-defined validation rules (TOR 1.12).
