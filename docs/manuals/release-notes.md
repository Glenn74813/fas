# Release notes and known issues (MP 23-35)

## Release 1.0, candidate for user acceptance (build `0.1.0-SNAPSHOT`, 2026-10-29)

The first complete release of the PCSO Financial Accounting System, for PCSO's user acceptance testing. Every
software requirement of the TOR that does not wait on PCSO or a partner is built. 474 of the 629 TOR clauses are
built, and the rest are deployment, process or contract items, or wait on the answers in
[PCSO-questions.md](../PCSO-questions.md). The per-clause comparison is in
[system-inventory.md](../phase1/system-inventory.md).

### What is in it

| Area | Contents |
|---|---|
| Accounting | Chart of accounts (the COA 2019 chart for GOCCs, effective-dated), manual and recurring journals with approval, posting from every module through posting rules, fiscal periods and year-end closing, books and ledgers, trial balances, financial statements with comparatives, cost allocation, foreign currency and revaluation, inter-branch accounting |
| Treasury | Orders of payment, official receipts, deposits, bank accounts, fund transfers, checks (preparation, two signatures, release, stale and cancelled checks, booklets, Positive Pay file), bank reconciliation, petty cash |
| Payables | Disbursement vouchers with taxes withheld and budget control, supplier invoices with the three-way match, late-delivery penalties, BIR Form 2307, payment requests, prepaid and accrued expenses, the supplier master |
| Receivables and billing | Agents' receivables and remittances, write-offs, collection letters and penalties, employee cash advances, revenue allocation and reallocation, forfeitures, billing with e-invoice queueing, recurring bills, statements of account, online payment links |
| Supply and property | Purchase requests and orders, framework agreements, receiving and inspection, requisitions, stock movements and counts, inventory valuation and analysis, the property register with ICS/PAR, transfers, repairs, depreciation, impairment, disposals, QR tags, photos, leases and the GAM forms |
| Budget and reports | Budget preparation with monthly phasing, utilization and control, amendments and overrides, the APP comparison, the Accomplishment Report, the cash-flow forecast, ad hoc reports; the home page dashboards and charts |
| Platform | Entra ID sign-in, roles and segregation of duties, approval workflows with delegation and escalation, settings approved by a second person, numbering, document templates, imports, attachments with malware scanning, notifications, the integration outbox, audit trail, operations (logs, security monitoring, recovery checks, retention and legal holds) |

### Documents delivered with it

- **Manuals:** [user manual](user-manual/README.md), [trainer manual](trainer-manual.md),
  [train-the-trainer manual](train-the-trainer-manual.md), [technical manual](technical-manual.md),
  [administrator guide](../ops/administrator-guide.md), [operations manual](../ops/operations-manual.md),
  [installation and deployment](../ops/installation-and-deployment.md),
  [backup and recovery](../ops/backup-and-recovery.md), [secure configuration](../ops/secure-configuration.md).
- **Design and reference:** [UML diagrams](../technical/uml/README.md),
  [data dictionary and ERDs](../technical/README.md), [report catalogue](../technical/reports.md) and
  [lineage](../technical/lineage.md), [integration matrix](../technical/integration-matrix.md), the API description
  (`frontend/src/api/openapi.json`).
- **Testing:** the [test plan](test-plan.md); each increment's results are in `docs/phase1/increment-NN.md`.

### Changes in the last increments

- **Increment 46:**
  - the look of the system: the PCSO logo and its colours, the dark-blue menu, the home page charts and the
    dashboard panels;
  - the UML diagrams and the report catalogue.
- **Increment 47:** 35 defects found while writing the user manual were fixed. They are listed in
  [review-findings.md](../phase1/review-findings.md). Among them:
  - budget overrides can be requested on screen;
  - the workflow administrator can see and reassign every open approval;
  - draft receiving reports, physical counts, property transfers and disposals can be cancelled;
  - the overdue cash-advance statements have a screen;
  - closing a bank account that still has a balance is refused;
  - a voucher whose supplier's tax category is mistyped is refused rather than withholding nothing;
  - refusals say in words what is missing, never a code;
  - times are shown in Philippine time throughout.

- **Increment 48:** BIR Form 2307 is printed through an approved document template; a sample of the form
  (`BIR_2307.html`) is supplied with the other samples. The demo portal has an account holding every role and about
  ten records behind every screen.
- **Increment 49:** 39 supply, property and procurement reports print in approved templates laid out after PCSO's
  report set (`docs/REPORT TEMPLATES`): the IAR, RIS, RSMI, stock and supplies ledger cards, RPCI, PAR, ICS, PTR,
  property and PPE ledger cards, RPCPPE, RPCSP, IIRUP, WMR, RLSDDP, RSPI, RegSPI, SPC, SPLC, lapsing schedule,
  property inventory form, and the master lists, registers and monitoring reports. Samples are supplied with the
  other templates. Every printed document names who prepared, checked, approved, issued and posted it, with dates,
  from its approval history; a report's preparer is whoever prints it.
- **Increment 50 (BIR registration, RMC 5-2021 Annex B):**
  - the General Journal, General Ledger, Sales Journal, Purchase Journal and Inventory Book as BIR books;
  - every printout and CSV carries PCSO's registered name, address and TIN, the software name and version, and who
    generated it and when; **Save as CSV** on every print;
  - BIR-format invoices with the Acknowledgment Certificate footer;
  - credit and debit notes on bills, with their own series and approval;
  - BIR Form 2306 for final tax; Forms 2307 and 2306 printed on the BIR's own January 2018 (ENCS) form, with the data in its boxes;
  - the audit trail as a printed report;
  - one session per user;
  - SQL Server change logging (`database-audit.sql`).

  The compliance matrix is [bir-annex-b.md](../technical/bir-annex-b.md). Migration **V7_3** adds the `bir.*` and
  `ap.input-vat-rate` settings (no values), the `bill.adjustment_note` table, the `BILL_NOTE` workflow and the
  `bill:note:approve` permission.
- **Text boxes and forms (after increment 50):**
  - fields in tables fill their column, and each column is wide enough for what it holds: text, amounts in millions,
    dates and choices;
  - account pickers take the width they are given;
  - fields set side by side in a dialog share the row instead of running past the dialog's edge;
  - long setting values wrap;
  - the approvals actions wrap;
  - a table too wide for the screen scrolls inside the page.

  Screens adjusted:
  - the statement layout editor, the journal and recurring journal editors, bill lines and late-payment penalties;
  - the supplier, item, petty cash fund and budget proposal dialogs;
  - the ledger, property, import and framework agreement filters.

  The journal editor shows **Balanced** beside **Add line**.

- **Increment 51 (Excel copies of the COA reports):** the supply, property, procurement and receiving reports save as
  Excel files that are copies of PCSO's own workbooks, filled with the system's data (**Save as Excel** in the print
  dialog). The workbook is attached to the report's template under Document templates and approved with it. Migration
  **V7_4** adds the layout columns. See [increment-51.md](../phase1/increment-51.md).
- **Help on every screen:** an (i) beside each title explains the module, its tasks step by step and how it connects to
  the other modules.
- **Inventory data check (fix):** for items costed at weighted average, the cost layers on hand are now re-valued at
  the average after every issue, transfer or return, so the **Cost layers on hand** table of the inventory valuation
  adds up to the stock balance (before, a layer kept its receipt value). Balances, stock cards and journals were
  already right. `InventoryDataCheckIT` now checks 52 inventory relationships on the demo data (layers, balances and
  stock cards; IARs against their POs, journals and invoices; RISs, transfers, adjustments, returns and counts; the GL
  inventory account against the stock on hand).

- **Increment 52 (COA references, high-priority gaps):**
  - no further cash advance while one is unliquidated, and a register of accountable officers' fidelity bonds;
  - low- and high-valued semi-expendables on separate ICSs, with accountability ending at the end of useful life;
  - lost property and relief from accountability, with the officer charged as COA Circular 2022-004 says;
  - a COA audit findings screen (status of audit recommendations; notices of suspension, disallowance and charge);
  - supporting documents on vouchers, journals, invoices, receipts and liquidations, with a required-documents checklist per kind of claim;
  - dishonored checks and cashier overages and shortages.

  Migration **V7_5**. See [increment-52.md](../phase1/increment-52.md).

- **Increments 53 to 56 (COA references, medium-priority gaps):**
  - chart of accounts: contra accounts and abnormal balances, the code structure, a chart changes import, statement layouts that cannot count an account twice, and funds added by approval;
  - petty cash limits per voucher, against split vouchers and for excluded accounts;
  - depreciation from the 15th-of-month rule, land not depreciated, changes in estimate, impairment reversal and impaired semi-expendables;
  - property donated, transferred in or built; the allowance for impairment of receivables; inventory written down to net realizable value; the year-end lists of unreplenished petty cash and unreleased checks;
  - the Report of Checks Issued, Report of Accountability for Accountable Forms, Report of Collections and Deposits, Liquidation Report, Petty Cash Voucher and Report of Paid PCVs; the Disbursement Voucher's payment boxes and the RPCPPE's officer fields;
  - more audit data for COA (who prepared and approved each entry; receipts, checks, stock movements and the audit log) and subsidiary ledgers compared with the GL.

  Migrations **V7_6** to **V7_8**. See [increment-53.md](../phase1/increment-53.md) to [increment-56.md](../phase1/increment-56.md).

- **Increments 57 and 58 (COA references, remaining gaps):**
  - the COA forms print as exact copies of COA's own (the GAM Volume II workbooks, and the scanned Annex forms of COA Circular 2022-004), and PCSO's report workbooks print the same way;
  - the notes to the financial statements, the statement of changes in equity by component, statements printed and exported, and the PPE roll-forward;
  - intangible assets, leases under PFRS 16, an investments register, and corrections of prior-period errors restating the comparatives;
  - due-date alerts, lost and stale check replacement, the officer clearance, the user access review, customer confirmation letters, COA audit adjustment tags and the schedule of taxes withheld due to the BIR.

  Migrations **V7_9** and **V8_0**. See [increment-57.md](../phase1/increment-57.md) and [increment-58.md](../phase1/increment-58.md).

Increments 46 to 49 added no migration; increment 50 adds V7_3, increment 51 V7_4, increment 52 V7_5 and increments 53, 54 and 56 V7_6 to V7_8 (55 adds none), increment 57 V7_9 and increment 58 V8_0, which run when the application starts.

### Installing or upgrading

Follow the [installation and deployment guide](../ops/installation-and-deployment.md). Back up the database
before an upgrade. The migrations run when the application starts, and they never edit a released script.

## Known issues

### To be decided by PCSO

| # | Issue | Question |
|---|---|---|
| R36 | Inter-branch entries and foreign-currency revaluations post without a second person and are not reversed from Journal entries | 113 |
| R37 | A check may carry any date | 114 |
| R38 | A returned budget amendment or override ends rejected and is requested again | 115 |
| — | On Budget › Overrides, a purchase request, order or requisition is shown by its reference rather than its number | — |

### Waiting on PCSO or a partner

These are built as far as possible and work with generic formats or simulators until the specification arrives. The
details are in the [integration matrix](../technical/integration-matrix.md).
- **Formats and rules:**
  - the Prize, Charity and Operating fund utilization statements, the APP and PPMP formats, and the agency
    remittance reports;
  - the DST base, LGU shares and revenue-allocation ratios. The ratios are settings, and wait on PCSO's approved
    values.
- **Interfaces:**
  - BIR EIS e-invoicing and the BIR returns other than Form 2307;
  - each bank's statement and Positive Pay formats, and electronic disbursement;
  - the lottery-system file layouts, HRIS and CSIS;
  - payment gateways and the SMS provider;
  - digital signatures.
- **Hardware and targets:** label printers and mobile scanners, and the performance targets.

### Before production

- **Settings and workflows:** PCSO approves the production settings and the steps of each workflow. A new
  installation has the setting keys but no values, and functions that need a missing value refuse with a message
  naming it.
- **Acceptance:**
  - user acceptance testing;
  - the independent vulnerability assessment and penetration test;
  - the data migration and its reconciliation;
  - BIR PTU.

  The test plan has the acceptance criteria.
