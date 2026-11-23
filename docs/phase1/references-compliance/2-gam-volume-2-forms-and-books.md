# Compliance review: GAM for NGAs 2016, Volume II (Books, Registries, Records, Forms, Reports)

Read-only review, 2026-11-20. Source: `docs/references/Volume-II-Accounting-Books-Registries-Records-Forms-and-Reports/` (Forms/*.xls converted to CSV, Summary PDF). The 2002 NGAS folders (`National-Government-Agencies-NGAs-Volume-II`, `NGAs-Manual/Natl-NGAS_Volume2`) were confirmed to be the old NGAS set and not used.

Paths below are relative to `/home/glenn/Documents/FAS`. `B/` = `backend/src/main/java/ph/gov/pcso/fas/`, `T/` = `docs/samples/coa-templates/`.

## Status rules used

- **Compliant**: the system holds the data and prints the GAM form through an approvable document template (sample in `T/`) with the prescribed fields.
- **Partial**: an equivalent exists but (a) prescribed fields or columns are missing or left blank on the template, or (b) the data exists only as a screen or report printed with the browser (`window.print()`) or CSV, not through an approvable template in the GAM layout.
- **Gap**: no book, form or report.
- **N/A**: NGA-only mechanism that PCSO, a GOCC on a corporate operating budget (COB) with commercial bank accounts, does not use: GAA appropriations, allotments, NCA/NTA, MDS, ORS, BTr remittances, DBM BAR/FAR reports.
- **PCSO decision**: the GAM form could apply to PCSO's off-budget or corporate setup, but whether it is required depends on PCSO or COA (CL-010, CL-096).

How the budget module works (checked first): `B/budget/BudgetApi.java:21` stages PRE_COMMITMENT → COMMITMENT → ACTUAL → DISBURSED on COB budget lines per fund, office and account, with amendments. It has no appropriation/allotment/NCA objects and no ORS/BURS document. `B/budget/internal/BudgetReports.java:30-41` gives utilization (budget, obligations, utilized, disbursed, balance), grouped by fund, office, account or expense class. That grouping is what TOR 21.6 calls the "Registry by PS / MOOE / CO". `B/budget/internal/BudgetController.java:54` gives a transaction ledger per budget line.

Approvable print templates in the system (`DocumentDataSource` / `ReportDocuments` implementations):
JEV (`B/accounting/internal/JournalDocuments.java:29`), BOOK_GENERAL_JOURNAL / BOOK_GENERAL_LEDGER (`B/accounting/internal/BookDocuments.java:40-46`), DV, supplier confirmation, transmittal slip (`B/accountspayable/internal/PayablesDocuments.java:53-62`), IAR, RIS, RSMI, Stock Card, SLC, RPCI and supply lists (`B/inventory/internal/InventoryDocuments.java:69-106`), PAR, ICS, PTR, PC, PPELC, RPCPPE, RPCSP, IIRUP, WMR, RLSDDP, RSPI, RegSPI, SPC, SPLC, lapsing schedule and property registers (`B/fixedassets/internal/PropertyDocuments.java:77-150`), PO summary (`B/procurement/internal/ProcurementDocuments.java:33`), BIR books and forms. Everything else is printed from the screen.

**Appendix numbering.** The Forms folder and the Summary PDF number the appendices differently from no. 68 on. Forms: 68 IPLC, 69 PC, 70 PPELC, 71 PAR, 72/72A RHA/RHAS, 73 RPCPPE, 74 IIRUP, 75 RLSDDP, 76 PTR, 77 CIPLC, 78 BAPC, 79 QRBA, 80/81 BRS. Summary PDF: 68 IPLC, 69/69-A RHA/RHAS, 70 PC, 71 CIPLC, 72 PPELC, 73 PAR, 74 RPCPPE, 75 IIRUP, 76 RLSDDP, 77 PTR, 78 BAPC, 79 QRBA. The samples follow the Forms numbering. This belongs under CL-096(a). `T/RPCSP.html` is labelled "Appendix 68", but 68 is the Investment Property Ledger Card in both numberings. The RPCSP is a COA Circular 2022-004 annex form and should be labelled that way.

## Appendix table

| App. | Name | Status | System equivalent | Missing / note |
|---|---|---|---|---|
| 1 | General Journal (GJ) | Partial | `T/BOOK_GENERAL_JOURNAL.html`; `B/accounting/internal/BookDocuments.java:40`; screen `B/accounting/internal/BooksController.java:25` | No P/R (posting reference) column. GAM records only transactions not in the special journals; the system's GJ holds every posted journal because no special journals exist. "Fund Cluster" prints the fund. |
| 2 | Cash Receipts Journal (CRJ) | Partial | GJ screen filtered by source module = cash (`BooksController.java:25-29`) | No columnar CRJ (Date, RCD/CRReg No., JEV No., collecting officer, collections/deposits Dr/Cr, sundry, recapitulation, certification). |
| 3 | Cash Disbursements Journal (CDJ) | Partial | GJ filtered by source module; Cash Disbursement Record (`B/cashmanagement/internal/CashReports.java:35`) | No CDJ book (JEV No., RCDisb No., disbursing officer, advances accounts Cr, expense Dr columns, recapitulation). |
| 4 | Check Disbursements Journal (CkDJ) | Partial | GJ filtered by checkmanagement; Check Disbursement Record (`B/checkmanagement/internal/TreasuryReports.java:127`) | No CkDJ book (JEV No., RCI/DV No., check serial from–to, disbursing officer, Cr cash in bank / Dr sundry, recapitulation). |
| 5 | General Ledger (GL) | Compliant | `T/BOOK_GENERAL_LEDGER.html`; `BookDocuments.java:44`; screen `B/accounting/internal/AccountingController.java:263` | Date, particulars, reference, Dr, Cr, balance and opening per account are all present. |
| 6 | Subsidiary Ledger (SL) | Partial | Screen `BooksController.java:37-48` (summary and detail per subledger type); AP supplier ledger `B/accountspayable/internal/ApController.java:174`; AR agent/employee ledgers `ArController.java:64`, `ArCollectionsController.java:185` | No approvable SL template (Entity, Fund Cluster, account title/UACS, Date, Particulars, Ref, Dr, Cr, Balance); printed from the screen only. |
| 7, 7A–7D | Registry of Revenue and Other Receipts (summary; RA/FAP; SAGF; IGF/RIF/BR; trust receipts) | N/A / PCSO decision (7C) | Revenue budget vs income `B/budget/internal/BudgetPlanningController.java:78` | NGA registries of collections remitted to BTr or retained under authority. 7C (retained income) is the closest to PCSO and needs a PCSO/COA decision. |
| 8 | Registry of Appropriations and Allotments (RAPAL) | N/A | COB budget lines and amendments (`BudgetController.java:59-68`) | No GAA appropriations or allotments at PCSO. |
| 9A–9D | Registry of Allotments, Obligations and Disbursements (PS, MOOE, FE, CO) | N/A | — | Built on ORS against allotments (NGA). |
| 10A–10D | Registry of Budget, Utilization and Disbursements (PS, MOOE, FE, CO) | Partial (PCSO decision on form) | Utilization grouped by expense class `BudgetReports.java:30-41`; per-line ledger `BudgetController.java:54`; screen `frontend/src/pages/BudgetPage.tsx` | This is the off-budget-fund registry and the GAM form nearest PCSO's COB (TOR 21.6). Missing: a per-transaction registry by class (Date, BURS serial no., UACS, budgeted amount, utilization, unutilized, disbursements, unpaid utilization split into due and demandable / not yet due). The report is a summary and has no template. Expense classes are inactive until `bud.expense-classes` is approved. |
| 11 | Obligation Request and Status (ORS) | N/A | — | GAA-funded obligations. |
| 12 | Notice of ORS Adjustment (NORSA) | N/A | — | — |
| 13 | Report of Advice to Debit Account Issued (RADAI) | N/A | — | MDS/ADA (NGA). |
| 14 | Budget Utilization Request and Status (BURS) | PCSO decision (Gap if required) | Commitment stage on PR/PO/DV (`BudgetApi.java:21`) | GAM uses BURS for off-budget, custodial and internally generated funds. The system records the commitment but has no BURS document (serial no., certification boxes A and B, status of utilization: obligation / payable / payment / balance). The DV's "ORS/BURS No." prints blank. |
| 15 | Notice of BURS Adjustment (NBURSA) | PCSO decision | Budget amendments | Follows the decision on 14. |
| 16 | Quarterly Physical Report of Operation (BAR No. 1) | N/A | — | DBM report; PCSO reports to GCG. |
| 17–19 | SAAODB (FAR 1), SAAODB by OE (FAR 1-A), LASA (FAR 1-B) | N/A | — | GAA allotment statements. |
| 20 | SABUDB (FAR 2) | Partial (PCSO decision) | Utilization report `BudgetReports.java` (budget, utilized, disbursed, balance; month range) | Missing: quarterly columns (Q1–Q4 utilization and disbursements), adjustments column, unpaid utilization split into due and demandable / not yet due, FAR 2 header (UACS org and funding source codes). No template. |
| 21 | SABUDB by Object of Expenditure (FAR 2-A) | Partial (PCSO decision) | Same report grouped by account | Same as 20. |
| 22 | Aging of Due and Demandable Obligations (FAR 3) | Partial | AP aging `ApController.java:167` (`VoucherService.java:140` AgingRow: payee, DV no., date, days, bucket, net) | FAR 3 is by obligation (ORS/BURS no.) with the FAR buckets and certification. Data is close; no template. |
| 23 | Monthly Report of Disbursements (FAR 4) | N/A | — | Disbursements against NCA. |
| 24 | Quarterly Report of Revenue and Other Receipts (FAR 5) | N/A | — | NGA. |
| 25 | Notice of Dishonored Checks | Gap | — | Nothing records a collected check bounced by the bank: no status, no notice, no reversal of the receipt. Search for dishonor/bounce/returned check finds nothing in `B/`. |
| 26 | Report of Collections and Deposits (RCD) | Partial | Collections and deposits register `B/cashmanagement/internal/CollectionService.java:373` (`CashController.java:218`); receipts with OR no., payor, natures, cash/check; deposits | No RCD per collecting officer and report no.: no OR range from–to, no "undeposited collections per last report / this report" roll-forward, no breakdown by account columns, no certification. Cashier sessions are not built (CL-064). Screen only. |
| 27 | Cash Receipts Register (CRReg) | Partial | Same register | Register exists by date range and fund; no per-officer running undeposited balance; no template. |
| 28 | Order of Payment (OP) | Partial | `CashController.java:157-175`; `frontend/src/pages/CashPage.tsx` | The data exists (OP no., payor, natures, amounts). No approvable OP template. |
| 29 | Cash Receipts Record (CRRec) | Partial | Same register | No collecting officer's cash book (collections / deposits / undeposited balance running). |
| 30 | Registry of Allotments and NCA (RANCA) | N/A | — | — |
| 31 | Registry of Allotments and NTA (RANTA) | N/A | — | — |
| 32 | Disbursement Voucher (DV) | Partial | `T/DISBURSEMENT_VOUCHER.html`; `PayablesDocuments.java:54`, fill at `:78-118` | Present: fund cluster, date, DV no., payee, TIN, address, particulars, RC, amount, accounting entry (title, UACS, Dr, Cr), boxes A, C, D with names and dates. Blank or missing: Mode of Payment boxes (MDS / commercial check / ADA / others) are unticked, though the payment method is known from the check or cash payment; ORS/BURS No.; MFO/PAP; Box E receipt of payment (Check/ADA No., date, bank name and account no., JEV No., OR No. and date), all held in checkmanagement and accounting but not passed to the DV. |
| 33 | Payroll | N/A / PCSO decision | — | Payroll belongs to the HRIS (CL-034). The FAS only receives the payroll voucher or journal through the interface. |
| 34 | Check and ADA Disbursements Record (CkADADRec) | Partial | Check Disbursement Record `TreasuryReports.java:127-131` (check date, check no., DV no., payee, particulars, amount, status, running total) | Missing: ORS/BURS no., UACS/nature of payment, and the cash-in-bank deposits / checks issued / balance columns (only a running total of checks). No template. |
| 35 | Report of Checks Issued (RCI) | Partial | Check Disbursement Record; checks disbursed `TreasuryReports.java:162` | No RCI document (RCI no., sheet, disbursing officer; columns Date, Check serial, DV/payroll no., ORS/BURS, RC code, payee, nature of payment, amount; recap by UACS; certification). The rows exist; there is no grouping by disbursing officer and no template. |
| 36 | Journal Entry Voucher (JEV) | Compliant | `T/JOURNAL_ENTRY_VOUCHER.html`; `JournalDocuments.java:29` | All prescribed fields, including the Collection / Check / Cash / Others boxes, RC, UACS, post ref, Dr/Cr, prepared and certified. |
| 37 | Cash in Bank Register (CBReg) | Partial | GL of the bank account; cash position `CheckController.java:152` | No per-bank register with deposits / withdrawals / balance and breakdown of payments by object. |
| 38 | Index of Payments (IoP) | Partial | Supplier ledger `ApController.java:174` (`VoucherService.java:144`: DV no., date, particulars, gross, tax, net, paid at) | Check no. not on the row; no template. |
| 39 | Advice of Checks Issued and Cancelled (ACIC) | N/A (bank file equivalent) | Positive Pay CSV `CheckController.java:157` | ACIC is MDS (NGA). The PCSO equivalent is Positive Pay / the bank's check-issued file (CL-062). |
| 40 | Cash Disbursements Record (CDRec) | Partial | `CashReports.java:35-40` (date, PCV/DV ref, book, payee, purpose, account, amount, cumulative) | No cash advance received / balance columns per disbursing officer; screen only. |
| 41 | Report of Cash Disbursements (RCDisb) | Partial | Report of cash disbursed `CashReports.java:42-46` (by book and account) | No RCDisb document per disbursing officer (report no., per-voucher lines, recap, certification); screen only. |
| 42 | LDDAP-ADA | PCSO decision | — | NGA MDS form. If PCSO pays by ADA through its commercial banks, the bank's own format applies (CL-062). |
| 43 | Cash Disbursements Register (CDReg) | Partial | `CashReports.java` | Same as 40. |
| 44 | Liquidation Report (LR) | Partial | Cash advance liquidations `ArCollectionsController.java:200-205`; `EmployeeAdvanceService.java:247-254` (lines: account, description, doc ref, amount; refund amount and reference) | No LR template (LR no., entity, fund cluster, RC, particulars, total, amount of cash advance per DV, amount refunded per OR, amount to be reimbursed, certifications A/B/C, JEV no.). |
| 45 | Itinerary of Travel (IoT) | Gap (PCSO decision) | — | Travel documents not modelled; may be scanned support on the cash advance or liquidation. |
| 46 | Reimbursement Expense Receipt (RER) | Gap (PCSO decision) | — | Same. |
| 47 | Certificate of Travel Completed (CTC) | Gap (PCSO decision) | — | Same. |
| 48 | Petty Cash Voucher (PCV) | Partial | `CashController.java:92-107`; `B/cashmanagement/internal/PettyCashService.java:81` | Data present (PCV no., date, payee, purpose, account, amount). No PCV template (boxes A requested/approved, B received payment, liquidation). |
| 49 | Report on Paid PCVs (RPPCV) | Partial | Replenishment raises one DV for all unreplenished PCVs (`CashController.java:115`) | No RPPCV report (per-PCV lines with RC, UACS breakdown, certification); it should be the attachment to the replenishment DV. |
| 50 | Petty Cash Fund Record (PCFRec) | Partial | Cash Disbursement Record per petty cash book (running total); fund balance `CashController.java:86` | Missing the receipts (replenishments) / payments / balance layout with breakdown by account. |
| 51 | Petty Cash Fund Register (PCFReg) | Partial | Same | Same. |
| 52 | ADA Disbursements Journal (ADADJ) | N/A / PCSO decision | — | MDS/ADA (NGA). |
| 53 | Summary of LDDAP-ADAs Issued and Invalidated ADA Entries (SLIIAE) | N/A | — | MDS. |
| 54 | Schedule of Accounts Payable (SAP) | Partial | AP aging / supplier ledger `ApController.java:167-174`; SL by type | No SAP form (per account: creditor, ref, amount, total agreeing to GL). |
| 55 | Schedule of Accounts Receivable (SAR) | Partial | AR balance / aging `ArController.java:73-78`; `B/accountsreceivable/internal/ReceivableService.java:157` | No SAR form; screen only. |
| 56 | Registry of Accounts Written-Off (RAWO) | Partial | Write-offs `ArController.java:148-156`; `B/accountsreceivable/internal/WriteOffService.java:69` | Write-offs are only for agents' rounding differences (TOR 25.x). The RAWO columns (debtor, date written off, authority / COA approval, amount, subsequent collections) are not kept; no template. |
| 57 | Supplies Ledger Card (SLC) | Compliant | `T/SUPPLIES_LEDGER_CARD.html`; `InventoryDocuments.java:81` | — |
| 58 | Stock Card (SC) | Compliant | `T/STOCK_CARD.html`; `InventoryDocuments.java:78` | — |
| 59 | Inventory Custodian Slip (ICS) | Compliant | `T/INVENTORY_CUSTODIAN_SLIP.html`; `PropertyDocuments.java:81` | All columns (qty, unit, unit cost, total, description, item no., useful life, received from / by). COA Circular 2022-004 annex version to confirm. |
| 60 | Purchase Request (PR) | Partial | Procurement PR screen and register `B/procurement/internal/ProcController.java:64`; `frontend/src/pages/ProcurementPage.tsx` | No PR template (PR no., office, RC code, stock/property no., unit, description, qty, unit cost, total, purpose, requested / approved). Printed from the screen. |
| 61 | Purchase Order (PO) | Partial | PO dialog `ProcurementPage.tsx:513` (`window.print()`); PO summary template `T/PO_SUMMARY.html` | No PO template (supplier, address, TIN, mode of procurement, place and date of delivery, delivery term, payment term, lines, amount in words, penalty clause, conforme, funds available, ORS/BURS no.). |
| 62 | Inspection and Acceptance Report (IAR) | Partial (minor) | `T/INSPECTION_ACCEPTANCE_REPORT.html`; `InventoryDocuments.java:69` | RC code prints blank; PO date and invoice date are missing; "Date Inspected" prints the IAR date, not a separate inspection date; the inspection officer is taken from the approver. |
| 63 | Requisition and Issue Slip (RIS) | Compliant | `T/REQUISITION_ISSUE_SLIP.html`; `InventoryDocuments.java:72` | Received-by name comes from the trail (blank unless an accept step exists). |
| 64 | Report of Supplies and Materials Issued (RSMI) | Compliant | `T/RSMI.html`; `InventoryDocuments.java:75` | — |
| 65 | Waste Materials Report (WMR) | Compliant | `T/WASTE_MATERIALS_REPORT.html`; `PropertyDocuments.java:113` | — |
| 66 | Report on the Physical Count of Inventories (RPCI) | Compliant | `T/RPCI.html`; `InventoryDocuments.java:85` | — |
| 67 | Report of Accountability for Accountable Forms (RAAF) | Gap | Check booklets `CheckController.java:141-147`; receipt and OP number series (numbering) | No RAAF (per accountable officer, monthly: beginning balance / receipts / issued / ending, with serial ranges, for checks, ORs, OPs). The data for checks and receipt series is mostly there. |
| 68 | Investment Property Ledger Card (IPLC) | Gap (PCSO decision) | — | No investment property handling (PFRS / PAS 40 class). Needed only if PCSO holds investment property. |
| 69 | Property Card (PC) | Compliant | `T/PROPERTY_CARD.html`; `PropertyDocuments.java:89` | — |
| 70 | PPE Ledger Card (PPELC) | Compliant | `T/PPE_LEDGER_CARD.html`; `PropertyDocuments.java:94` | Accumulated depreciation and impairment, adjusted cost, repair history all present. |
| 71 | Property Acknowledgment Receipt (PAR) | Compliant | `T/PROPERTY_ACKNOWLEDGMENT_RECEIPT.html`; `PropertyDocuments.java:77` | Issuer's position/office prints blank (minor). |
| 72, 72A | Registry of Heritage Assets (and Summary) | N/A / PCSO decision | — | Only if PCSO holds heritage assets. |
| 73 | Report on the Physical Count of PPE (RPCPPE) | Partial | `T/RPCPPE.html`; `PropertyDocuments.java:99` | The accountability line ("For which [accountable officer], [designation], [entity] is accountable, having assumed such accountability on [date]") prints blank: no field. "Type of PPE" prints the office, not the PPE class. |
| 74 | IIRUP | Partial | `T/IIRUP.html`; `PropertyDocuments.java:109` | Fund cluster, accountable officer, designation and station print blank (no fields); all 18 columns present. |
| 75 | Report of Lost, Stolen, Damaged or Destroyed Property (RLSDDP) | Compliant | `T/RLSDDP.html`; `PropertyDocuments.java:116` | Check PCSO's version for the PAR/ICS no. and police report / notary fields. |
| 76 | Property Transfer Report (PTR) | Compliant | `T/PROPERTY_TRANSFER_REPORT.html`; `PropertyDocuments.java:85` | Designations print blank (minor). |
| 77 | Construction in Progress Ledger Card (CIPLC) | Gap | CIP only as an account that capitalised cost may come from (`B/fixedassets/internal/AdjustmentService.java:38`) | No CIP project ledger (contract, contractor, progress billings, retention, cost to date). |
| 78 | Biological Assets Property Card (BAPC) | N/A | — | PCSO has no biological assets. |
| 79 | Quarterly Report of Biological Assets (QRBA) | N/A | — | — |
| 80 | Bank Reconciliation Statement, MDS | N/A | — | MDS. |
| 81 | Bank Reconciliation Statement, AGDB | Partial | `B/bankreconciliation/internal/ReconService.java:67` (bank balance, deposits in transit, outstanding checks, adjusted bank; book balance, unbooked Dr/Cr, adjusted book; difference); `frontend/src/pages/BankReconPage.tsx:232` | The data matches the two-way BRS layout; printed from the screen, no approvable template; no certification block. |

### Related reports outside Volume II (asked for)

| Report | Status | System equivalent | Note |
|---|---|---|---|
| Trial balance (pre- and post-closing) | Partial | `AccountingController.java:239` (screen), `:245` CSV; post-closing `BooksController.java:51`; consolidated `InterBranchController.java:37` | No approvable template (entity, fund cluster, as of, UACS, title, Dr, Cr, certified by). Not a Vol II appendix (format in Vol I / Vol III). |
| Financial statements (SFP, SCI, SCE, SCF) | Partial | `B/financialreporting/internal/StatementController.java:27-38`; `StatementsPage.tsx:69` | Screen print; formats depend on CL-010 / CL-082. |
| AR / AP aging | Partial | `ArController.java:78`, `ApController.java:167`, `BillingController.java:185` | Screen print only. |

## Counts (one row per appendix line above; 7A–7D, 9A–9D, 10A–10D, 17–19 and 72/72A each counted as one line)

Counting the 79 appendix rows of the table (1–81, with 17–19 as one row):
- **Compliant: 14** (5 GL, 36 JEV, 57 SLC, 58 SC, 59 ICS, 63 RIS, 64 RSMI, 65 WMR, 66 RPCI, 69 PC, 70 PPELC, 71 PAR, 75 RLSDDP, 76 PTR)
- **Partial: 35** (1, 2, 3, 4, 6, 10, 20, 21, 22, 26, 27, 28, 29, 32, 34, 35, 37, 38, 40, 41, 43, 44, 48, 49, 50, 51, 54, 55, 56, 60, 61, 62, 73, 74, 81; 10A–D and 20–21 also need a PCSO decision on the form)
- **Gap: 7** (25 dishonored checks, 45 IoT, 46 RER, 47 CTC, 67 RAAF, 68 IPLC, 77 CIPLC; 45–47 and 68 are conditional on a PCSO decision)
- **N/A: 18** (7, 8, 9, 11, 12, 13, 16, 17–19, 23, 24, 30, 31, 33, 39, 53, 78, 79, 80; 7C, 33 and 39 with notes)
- **PCSO decision: 5** (14 BURS, 15 NBURSA, 42 LDDAP-ADA, 52 ADADJ, 72/72A RHA if heritage assets exist)

Total 14 + 35 + 7 + 18 + 5 = 79.

## Prioritized real gaps

1. **DV (App. 32) blanks.** Mode of Payment boxes, ORS/BURS No., MFO/PAP, and Box E (check/ADA no. and date, bank and account no., JEV no., OR no.) print empty although checkmanagement and accounting hold most of them. The DV is the most-audited form. Add the fields to `PayablesDocuments.java:54` and fill them from the check or cash payment and the posting journal.
2. **No Report of Checks Issued (App. 35) or Report of Collections and Deposits (App. 26) as documents.** COA requires both daily or periodically from the disbursing and collecting officers, and they are the source of the CkDJ and CRJ. The data exists (`TreasuryReports.java:127`, `CollectionService.java:373`). Missing: per-officer grouping, report numbers, OR and check serial ranges, the undeposited balance roll-forward (needs cashier sessions, CL-064), the recap by account, the certification, and an approvable template.
3. **Special journals CRJ / CDJ / CkDJ (App. 2–4).** No columnar journal books with recapitulation, so GJ is not limited to "other" entries. Decide with PCSO and COA whether PFRS/BIR books (GJ, GL, sales, purchase) replace them. If not, build them as `ReportDocuments` books over journals filtered by source (the JEV already classifies Collection, Check, Cash and Others at `JournalDocuments.java:52-55`).
4. **Report of Accountability for Accountable Forms (App. 67).** Missing entirely. COA requires it monthly for checks and ORs. The check booklets and receipt number series already hold most of the data.
5. **Budget forms for a GOCC (App. 10A–D RBUD, 14 BURS, 20/21 FAR 2/2-A).** TOR 21.6 asks for a registry by PS / MOOE / CO, but `BudgetReports` gives only a summary. There is no BURS document and no due-and-demandable / not-yet-due split. Raise a clarification (extends CL-010 and CL-058): does PCSO issue a BURS (or its own obligation slip) per commitment? If yes, number commitments and print BURS and RBUD templates.
6. **Notice of Dishonored Checks (App. 25).** A bounced collection check has no status, no reversal of the receipt and deposit, and no notice.
7. **Liquidation Report (App. 44), PCV (48) and RPPCV (49) templates.** The data exists, but none of them prints in GAM form. The RPPCV should be generated as the support of the replenishment DV.
8. **Property form field holes.** RPCPPE (73): no accountable officer, designation or date of assumption; "type of PPE" shows the office. IIRUP (74): no fund cluster, accountable officer, designation or station. IAR (62): no RC code, PO date, invoice date or separate inspection date. Fix the label on `T/RPCSP.html` ("Appendix 68" is the IPLC).
9. **PR / PO (App. 60–61), OP (28), SL (6), SAP/SAR (54–55), BRS (81), trial balance.** Data complete or nearly complete, but printed from the screen. Add approvable templates so PCSO can sign off on the formats (TOR 1.22).
10. **CIPLC (77), IPLC (68), RAWO (56) detail, travel forms (45–47).** Lower priority and conditional: confirm with PCSO whether it has CIP projects, investment property, general write-offs under COA authority, and in-system travel claims.
