# Increment 48: Form 2307 as a template, an all-roles demo account, and demo data on every screen

**Date:** 2026-11-10 · **Scope:**
- BIR Form 2307 printed through an approved document template laid out from PCSO's copy of the form (`docs/2307.jpg`);
- a demo account holding every role;
- about ten demo records behind every menu page, including My accountability, Approvals and My alerts for that account.

**Status:** built and tested (§2).

## 1. What was built

| Area | Delivered |
|---|---|
| BIR Form 2307 | A new document type `BIR_2307` (`accountspayable.internal.Bir2307Documents`) fills the form from `Bir2307Service`. The reference is `<supplier ID>:<year>-Q<quarter>`, so each quarter's certificate has its own original and reprints. The sample template `docs/samples/coa-templates/BIR_2307.html` reproduces the September 2005 (ENCS) form: digit boxes for the period and TINs, the payee and payor parts, ten expanded-withholding lines and eight business-tax lines with totals, the declaration and both signature blocks. The BIR seal is an empty circle. The **Certificate** button on Payables › BIR 2307 now prints through the approved template, with the certificate's notes shown above it. The form that was built into the screen has been removed, so the layout is PCSO's to approve and change under Document templates. |
| All-roles demo account | "Demo All Roles" on the demo sign-in page holds every role in the role table. It is granted in the demo data only, never by a migration. Maker-checker still applies: it cannot approve what it prepared. |
| Demo data | `localportal.DemoData` loads the foundation (users, chart, settings, number series, posting rules, the earlier sample records), then four areas in turn (`DemoArea`, `DemoContext`): `TreasuryPayablesDemo`, `ReceivablesDemo`, `SupplyPropertyDemo` and `AccountingAdminDemo`. Each area creates its records through the modules' services and real approvals by a second user, using new `*DemoSupport` helpers in the modules' test packages. Statuses are mixed (drafts, waiting for approval, approved, posted, paid, rejected, cancelled). `DemoDataIT` starts the demo portal and checks each area's minimum counts. |

### Records per screen

- **Ten or more:**
  - bank accounts, orders of payment, receipts, deposits, fund transfers, petty cash vouchers, checks and bank reconciliations;
  - vouchers, payment requests, supplier invoices, expense schedules and suppliers;
  - agents, employees, cash advances, liquidations, remittances, collection letters and cases, games, sales, prizes;
  - customers, bills, recurring bills, e-documents and payments;
  - purchase requests, purchase orders, plan items, items, warehouses, IARs, requisitions and stock documents;
  - assets, PAR/ICS, transfers, repairs, disposals and leases;
  - manual journals, recurring journals, allocation rules and runs, exchange rates;
  - budget proposals, amendments, overrides and lines;
  - saved ad hoc reports, organization units, delegations, error log entries and alert subscriptions.
- **Demo All Roles:**
  - My accountability: 10 items on 3 PARs and 2 ICSs;
  - Approvals: more than 27 waiting;
  - My alerts: 10 subscriptions.
- **Fewer, on purpose:** a few are fewer where ten would be unrealistic, or would break a browser test that expects a single record:
  - write-offs 4, fees 5, recalculations 0 (`revenue-reallocation.spec.ts` expects exactly one);
  - framework agreements 5, inventory counts 5, property counts 4, depreciation runs 9;
  - currencies 7, API keys 7, legal holds 5;
  - the integrations outbox is empty.

## 2. Test evidence

| Suite | Result |
|---|---|
| Backend unit tests, including two new `Bir2307Test` cases (the form's boxes and blank lines; the certificate reference) and `SampleTemplatesTest` (6 samples) | pass |
| `DemoDataIT`: the demo portal starts with all four areas and meets every minimum | pass |
| Backend full `verify`: 178 unit and 232 integration tests (with `DemoDataIT`) | pass, BUILD SUCCESS |
| Frontend typecheck | pass |
| Browser tests (Playwright) against :8181 restarted on this build | 40 of 44 passed on the first run. Four tests assumed a sparse demo and were narrowed to find their own record, after which they pass: a text filter for "Demo opening balance" (journal print, ad hoc report), the system client's own card, and an approved voucher of the demo supplier for the history. |

## 3. Migrations

None.
