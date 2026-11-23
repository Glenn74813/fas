# Increment 46: the look of the system, home page charts, the UML diagrams and the report catalogue

**Date:** 2026-10-28 to 2026-10-29 · **Scope:**
- the user's requests on the look of the system: the PCSO logo, a theme in the logo's colours, a dark-blue menu,
  charts on the home page and a tidier dashboard (MP 21-01);
- the UML and design diagrams (MP 23-02 to 23-09, 23-11);
- the documentation of every report, and the source-to-report lineage (MP 23-01, 23-15).

**Status:** built and tested (§2). Nothing is `VERIFIED` in the register. The diagrams and the report catalogue
still need PCSO's review.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Logo and theme | The PCSO logo (`docs/logo.svg`, cleaned copy in `frontend/src/app/pcso-logo.svg`) replaces the "FAS" badge in the header and is the browser-tab icon. The theme takes the logo's colours, in one place (`brand` in `frontend/src/app/theme.ts`):<br>• blue `#0038a8` as the main colour: header, buttons, links, tabs and chart bars;<br>• a deeper blue for the menu panel, with light text;<br>• gold `#fcd116` as the accent: the line under the header, the open page in the menu, the avatar;<br>• red `#ce1126` for errors;<br>• blue-tinted greys for the page, hover and table headers. | MP 21-01 |
| Home page charts | Monthly column charts of the last 12 months, each person seeing only those their permissions allow: journals posted (Accounting), collections (Treasury) and vouchers paid (Payables). Each shows the period total and this month, a value per month on hover and an accessible table, and says so when there was no activity. They come from a new extension point, `shared.reporting.DashboardTrend`, and `GET /api/v1/dashboard/trends`; another module adds a chart by declaring one bean. The charts are drawn in plain SVG (`frontend/src/app/TrendChart.tsx`): no chart library was added. | MP 21-01 |
| Dashboard figures | One panel per area with a header and icon, an orange "needs action" badge when a figure asks for action, and the figures side by side in even columns. Notes under amounts read "3 vouchers" instead of "voucher(s)" (`DashboardFigure.Value.countOf`). The top tiles have icons. | MP 21-01 |
| UML: generated from the code | `UmlDocsTest` writes `docs/technical/uml`:<br>• **component diagram:** the modules and their dependencies, from Spring Modulith's verified model of the code;<br>• **class diagrams:** for each module, the types it publishes to the others, with their fields, methods and links.<br>The test fails when a diagram falls behind the code. | MP 23-05, 23-11 |
| UML: generated from a new installation | `SchemaDocsIT` now also writes:<br>• **use case diagrams:** for each module, the roles and what each may do there;<br>• **activity diagrams of every approval workflow:** steps, amount thresholds, time limits and escalation, reject and return. | MP 23-04, 23-07 |
| UML: drawn from the code | `docs/technical/uml/README.md` (index), with:<br>• the system architecture, deployment and data-flow (context and level 1) diagrams;<br>• the procure-to-pay and collect-to-reconcile activity flows.<br>`states.md` has the status diagrams of journals, vouchers, checks, orders of payment and receipts, purchase requests and orders, bills, imports and budget proposals. Each transition was traced to the method that makes it. `sequences.md` covers manual journal approval, voucher to check release, collection to deposit, online bill payment, outbox delivery and bulk import. | MP 23-02, 23-03, 23-06, 23-07, 23-08, 23-09 |
| Report catalogue and lineage | `docs/phase0/tools/reports.py` reads the code and writes:<br>• **`docs/technical/reports.md`:** all 68 reports, by module. Each has its purpose, permission, filters, the fields it returns (from the Java result types), totals, the tables it reads, the other modules it uses, the screen that shows it and whether there is a CSV file;<br>• **`docs/technical/lineage.md`:** each table, with the reports and screens that read it.<br>The tables include those read through JPA repositories and through the extension points behind the accomplishment report, the cash forecast and ad hoc reports. The script fails when a report has no title, purpose or permission check. Budget utilization had no description in the code, so one was added; 17 descriptions that the code gives only for a whole family of reports, or not at all, are given per report in the script. | MP 23-01, 23-15 |
| One local portal | At the user's request, the local demo runs on :8181 only. `.claude/launch.json` keeps one entry, which builds the screens and serves them itself, and the browser tests run against :8181 instead of starting their own copy. | — |

All 157 Mermaid diagrams under `docs/technical/uml` and `docs/technical/erd` were parsed with Mermaid 11.4.1, and
none failed. A sample was rendered and looked at.

## 2. Test evidence

| Suite | Tests | Result |
|---|---|---|
| Backend unit, web, architecture and modularity tests, including the new **UmlDocsTest** (the generated diagrams equal the committed ones) | 173 | pass |
| Backend SQL Server integration tests, including **SchemaDocsIT** with the use cases and workflow activities | 227 | pass |
| Frontend unit tests (Vitest), including the new chart helpers | 87 | pass |
| Browser tests against :8181: dashboards and operations, the accessibility sweep over every menu page and tab, and the shell | 9 | pass |
| `DashboardIT`: each role gets only its own figures and series, 12 months each | 2 | pass |

## 3. Migrations

None.

## 4. What remains

All software is built. These deliverables remain:
- the user manual, trainer manual and train-the-trainer manual (MP 23-17, 23-18, 23-22);
- the technical manual, the integration matrix, the test plan and the release notes (MP 23-20, 23-27, 23-28, 23-35).

These outside parties hold the rest:
- **PCSO:** UAT, data migration and the BIR PTU;
- **independent testers:** vulnerability assessment and penetration testing;
- **the contract:** training delivery, the rollout, the warranty and the SLA.
