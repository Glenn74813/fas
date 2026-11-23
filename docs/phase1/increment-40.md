# Increment 40: property activity feed, property reports, pivot and chart

**Date:** 2026-10-27 · **Scope:** three more TOR requirements not started before:
- a real-time status feed in the property module (TOR 22.2.1);
- slice-and-dice pivot analysis and charts of reports (TOR 22.2.2);
- management viewing, downloading and printing selected property reports (TOR 22.3.4).

**Status:** built and tested on SQL Server 2025 (§2). Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Property activity | **Property › Activity** shows the live state of property work, updated every 10 seconds while the page is open (it can be paused):<br>• **Open now:** registrations waiting for approval; transfers and returns, depreciation runs and disposals being prepared or waiting for approval; counts in progress; impairments and improvements waiting; property out for repair.<br>• **Decided in the last seven days:** decisions with who made them and why.<br>• **Property card entries:** every entry as it is made (registered, issued, transferred, depreciated, disposed …), newest first, with new ones highlighted.<br>Each refresh asks only for entries after the last one the page has. | TOR 22.2.1 |
| Pivot and chart | When an ad hoc report is summarised, its result can be shown three ways:<br>• **Table:** as before.<br>• **Pivot:** one group column across, the others down, a total in each cell, with row, column and grand totals. Past 24 values across, the smaller ones are added under "Other".<br>• **Chart:** a bar chart of a total by one group column, largest first, the rest as "Others".<br>Only totals and counts are offered as values, since averages and extremes do not add up. Everything is drawn in the browser from the report's result, without a third-party charting library (see RK-L02). | TOR 22.2.2 |
| Property reports | The **property register** is now a set of records in the ad hoc builder, alongside GL lines, vouchers and receivables.<br>• **Fields:** property number, description, class, kind, status, fund, office, location, PO and IAR, warranty and insurance dates, cost, depreciation, impairment and book value.<br>• **Period:** the acquisition date, and a report may cover the whole register (up to 100 years).<br>• **Use:** management views a report, exports it to CSV, prints it (new **Print** button), and saves and shares it. The property officer and approver may now run ad hoc reports. | TOR 22.3.4 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 167 | pass |
| SQL Server ITs from increments 1–39 | 211 | pass |
| **PropertyOpsIT**, new test: the feed returns new card entries after its cursor and nothing more; a registration waiting for approval shows as open work; staff without property access are refused. | 1 | pass |
| **AdHocReportsIT**, new test: the property register queries on all its fields and as a summary by class over 100 years; longer is refused. | 1 | pass |
| **Total** | **380** | **pass** |

Frontend: typecheck and 80 tests pass. New tests cover:
- pivot rows, columns and totals;
- folding long lists into "Other";
- chart series;
- merging feed entries.

The API contract covers 433 spec paths.

E2E: 40 tests, all passing. The ad hoc test now also shows the summary as a chart and back. The property photo test also opens the live Activity tab.

## 3. Migrations

`V6_8__property_reports.sql` lets the property officer and approver run ad hoc reports.

## 4. Next

Standard item coding across procurement, inventory and property (TOR 22.3.2).
