# Compliance review: GAM for NGAs (2016), Volume I, against PCSO FAS

**Source reviewed:** `docs/references/Volume-I-Accounting-Policies-Guidelines-and-Procedures-and-Illustrative-Accounting-Entries.pdf` (COA, GAM for NGAs, Vol. I, 493 pp.): Chapters 1–21 read for system-implementable rules. Chapter 22 (illustrative entries) is treated as one row, because entries come from posting rules.
**Code reviewed:** `backend/src/main/java/ph/gov/pcso/fas/**` (written below as `<module>/internal/X.java:line`), migrations in `backend/src/main/resources/db/migration` (written as `Vx_y__name.sql:line`), `frontend/src/pages`, `docs/samples`, `docs/phase0`.
**Review type:** read-only. Nothing was edited and git was not run.

**Framing used**
- PCSO is a GOCC. Under the TOR, PFRS governs accounting and inventory, and GAM governs PPE, semi-expendable property and their forms (CL-010, `docs/phase0/L-clarification-register.md:19`). For GOCCs, GAM-NGA is therefore *guidance* outside PPE.
- The system uses the GOCC Revised Chart of Accounts (COA Circular 2020-002, `docs/samples/coa-chart/chart-of-accounts-2019.csv`). It has no MDS, NCA or TRA cash accounts.
- Where GAM prescribes a value that PCSO must set (threshold, useful lives, accounts, formats), "the system lets PCSO configure it" is classed as **PCSO decision** when nothing is set yet, or **Compliant** when the mechanism fully covers the rule.

**Old NGAS:** `docs/references/National-Government-Agencies-NGAs-Volume-I/` and `docs/references/National-Government-Agencies-NGAs-Manual/Natl-NGAS_Volume1/` are the 2002 *Manual on the New Government Accounting System* (COA Circular 2002-002; the Ch1–6 .doc files in the two folders have the same MD5). GAM 2016 Ch1 states that it revised that NGAS manual (Vol. I p. 1). The NGAS files are superseded and were not reviewed further. (The path `NGAs-Manual/Natl-NGAS_Volume1` named in the brief is actually `National-Government-Agencies-NGAs-Manual/Natl-NGAS_Volume1`.)

## Summary

| Status | Count |
|---|---|
| Compliant | 54 |
| Partial | 27 |
| Gap | 26 |
| PCSO decision | 10 |
| Not applicable to PCSO | 14 |
| **Total** | **131** |

---

## Ch 2: General provisions, books of accounts, fund accounting, basic disbursement rules

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| General Journal and General Ledger kept as books | Ch2 §12(a)(1), (b)(1) | Compliant | `accounting/internal/BookDocuments.java:40-44`; `accounting/internal/JournalReports.java:64` | Printed and exported as books. |
| Special journals: Cash Receipts Journal, Cash Disbursements Journal, Check Disbursements Journal | Ch2 §12(a)(2)-(4) | Partial | Nearest equivalents: `checkmanagement/internal/TreasuryReports.java:35` (Check Disbursement Record), `cashmanagement/internal/CashReports.java:53` (Cash Disbursement Record), `cashmanagement/internal/CollectionService.java:373` (receipts and deposits register); the GJ can be filtered by source module (`JournalReports.java:64`) | No CRJ, CDJ or CkDJ in journal format with account columns, and no template for one (`docs/samples/coa-templates` holds GJ, GL, Sales, Purchase and Inventory books only). Acceptable if PCSO and COA accept GJ + registers. |
| Subsidiary ledgers behind control accounts; control accounts not posted by hand | Ch2 §12(b)(2); Ch19 §49 | Compliant | `V2_0__accounting.sql:37` (a control account must have a subledger type); `accounting/internal/JournalService.java:491-494`; `JournalReports.java:145` (SL summary/detail) | |
| Books kept by fund; each fund self-balancing | Ch2 §13 | Compliant | `accounting/internal/JournalRules.java:82-85` (FUND_UNBALANCED); `journal_line.fund_code` `V2_0__accounting.sql:160` | |
| Fund clusters 01–07 (Regular, FAPs, Special Accounts, IGF, BRF, Trust) | Ch2 §13, Annex P | PCSO decision | Funds are data: `V1_2__organization.sql:21-31` seeds OPERATING, CHARITY, PRIZE | PCSO's funds come from its charter, not the NGA cluster codes. A trust fund can be added as a row. |
| Budget and Financial Accountability Reports (FAR 1–5, BAR 1) | Ch2 §14; Ch3 §31-32 | Not applicable to PCSO | No appropriation or allotment objects (see Ch3) | COA-DBM JC 2013-1 covers GAA-funded agencies. PCSO is a self-funded GOCC with a COB. AP aging (similar to FAR 3) exists: `accountspayable/internal/VoucherService.java:652`. Confirm with PCSO Budget. |
| Accountable officers bonded; cash accountability not above the bond | Ch2 §3; Ch6 §14(d), §36(a)(3) | Gap | Bonds exist only for lottery agents (`V3_3__revenue_receivables.sql:17`); custodians are any permission holder (`cashmanagement/internal/PettyCashService.java:122-128`) | No bond amount or expiry for collecting officers, disbursing officers or PCF custodians, and no limit check. |
| Certification of availability of funds before obligation and disbursement | Ch2 §36-37 | Compliant | `budget/internal/BudgetControl.java:72` (availability), `:96` (move); DV budget check `accountspayable/internal/VoucherService.java:42-44` | Overrides need a second approver (`V2_1__budget.sql:84-100`). |
| No overdraft: no check beyond the cash balance | Ch2 §38 | Compliant | `checkmanagement/internal/CheckService.java:149-152` (hard stop, no override); cash payments limited to cash on hand (`cashmanagement/internal/CashPaymentService.java:120-124`) | |
| Checks drawn only on approved DVs; checks recorded daily | Ch2 §41-42 | Compliant | `CheckService.java:30-36`; `TreasuryReports.java:35-41` | |
| JEV for every entry; preparer differs from approver; posted entries cannot change | Ch2 §12; Ch19 §59 | Compliant | `V2_0__accounting.sql:145` (ck_journal_sod), `:195` (immutability trigger); `docs/samples/coa-templates/JOURNAL_ENTRY_VOUCHER.html` | The JEV layout is a sample until PCSO approves it (CL-096). |

## Ch 3: Budget execution, monitoring and reporting

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Registry of Appropriations and Allotments (RAPAL); Registries of Allotments, Obligations and Disbursements (RAOD); ORS; NCA-based fund release documents | Ch3 §3, §8-17 | Not applicable to PCSO | The budget ledger has no appropriation or allotment level: `V2_1__budget.sql:9-28`; the GOCC chart has no MDS or NCA accounts | NGA/GAA-specific. PCSO runs on a DBM-approved Corporate Operating Budget. |
| Registries of Budget, Utilization and Disbursements (RBUD) by expense class | Ch3 §18, §20, §23 | Partial | Stage ledger per line (`V2_1__budget.sql:9-50`: pre-commitment, commitment, actual, disbursed); "Registry of Budget Utilization (PS, MOOE, CO)" preset `frontend/src/pages/BudgetPlanning.tsx:22`; classes from `bud.expense-classes` (`budget/internal/BudgetReports.java`, CLASSES_KEY) | The data is there. There is no RBUD layout per class with a BURS-number column, and FE (financial expenses) exists only if PCSO adds it to the classes. |
| Budget Utilization Request and Status (BURS) as a numbered document certified by the budget officer, referenced on the DV | Ch3 §19-20 | Gap | DV template leaves "ORS/BURS No." blank: `docs/samples/coa-templates/DISBURSEMENT_VOUCHER.html:21`; no ORS or BURS entity anywhere in the code | Commitments are recorded against source documents (PR, PO, DV) but get no BURS number and no Section C status. |
| Adjustment of budget utilization (NBURSA) | Ch3 §21-22 | Partial | Movements between stages with source references and audit (`V2_1__budget.sql:31-50`) | No adjustment notice document. |
| Disbursements recorded against utilization | Ch3 §23 | Compliant | DISBURSED stage `V2_1__budget.sql:49`; `periodDisbursed` in `BudgetReports.java` Row | |
| Expenditure classes (PS, MOOE, FE, CO) | Ch3 §4 | PCSO decision | `bud.expense-classes` (BudgetReports header): everything is UNCLASSIFIED until set | |
| UACS dimensions (MFO/PAP, location) on DV and JEV | Ch3 §3; DV/JEV forms | Gap | No PAP or MFO dimension in code or schema (search found none); DV template MFO/PAP column empty `DISBURSEMENT_VOUCHER.html:23-26` | Confirm whether PCSO reports by PAP (it is in the COB). The responsibility center is captured. |
| Statement of Comparison of Budget and Actual Amounts: original vs final budget, actual on comparable basis, differences, explanation of changes, reconciliation to cash flow | Ch3 §25-30; Ch19 §21 | Partial | Annual budget (original + amendments) vs utilized: `BudgetReports.java` Row (annualBudget, ytdUtilized, balance); amendments with kind and reason `V2_1__budget.sql:57-70`; revenue budget vs actual `BudgetReports.java:211` | No separate original and final columns, no SCBAA layout, and no reconciliation of budget-basis actuals to the cash flow statement. |
| Budget monitoring with approved overrides; separation of duties | Ch3 §5 | Compliant | `V2_1__budget.sql:84-100` (override, ck_bo_sod); `BudgetControl.java:191` | |

## Ch 4: Responsibility accounting

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Responsibility center on every transaction | Ch4 §3-4 | Compliant | `journal_line.org_unit_id` `V2_0__accounting.sql:162`; DV/JEV templates show the responsibility center | |
| Revenue and costs reported by responsibility center; regional breakdown of income and expenses | Ch4 §5-6; Ch19 §47(c) | Compliant | `accounting/internal/LedgerReports.java:69` (TB by unit incl. sub-units); `accounting/internal/InterBranchService.java:33-35` | |
| Allocation of common costs to centers | Ch4 §4 | Compliant | `accounting/internal/CostAllocationService.java` (rules RATIO/VARIABLE/CRITERIA, approved runs) | |

## Ch 5: Revenue, other receipts, collections and receivables

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Exchange revenue recognized when earned (accrual) | Ch5 §6-7 | Compliant | `revenueallocation/internal/SalesService.java:30-31,180` (sales recognized by draw) | |
| Advance receipts held as a liability until earned | Ch5 §30; Ch19 §53(b) | Compliant | `SalesService.java:30-31` (SALES/ADVANCE until the draw is held) | |
| Pre-numbered ORs; order of payment by another person; cancellation only with approval; voided numbers kept | Ch5 §39-40 | Compliant | `cashmanagement/internal/CollectionService.java:31` (SOD-03), `:206`, `:286-317` | |
| Daily deposit of collections; Report of Collections and Deposits | Ch5 §39-40 | Partial | Deposits `CollectionService.java:322`; register `:373`; undeposited list `cashmanagement/internal/CashController.java:196` | No RCD form or template, and no control or alert for collections not deposited by the next banking day. |
| Dishonored checks: NDC; cancel the OR after deposit; Other Receivables (prior-year collections against Accumulated Surplus); redemption only in cash or certified check | Ch5 §32-34 | Gap | A deposited receipt cannot be cancelled: `CollectionService.java:304-305`; no dishonored or returned check handling anywhere (search found none); bank recon can only mark an item "BOOKED" with a note: `bankreconciliation/internal/ReconService.java:117-121` | Has to be done by manual JEV, with no tracking of the drawer's receivable. |
| Cash overage of a collecting officer to Miscellaneous Income; shortage to Due from Officers and Employees | Ch5 §35-36 | Gap | Only agent remittance shortages (`accountsreceivable/internal/RemittanceService.java:224`) and stock counts | No cash count or overage/shortage process for cashiers. |
| Impairment of receivables; allowance for impairment | Ch5 §9; Ch7 §10; Ch19 §51(d) | Gap | `accountsreceivable/internal/WriteOffService.java` writes off small residuals only (header); search found no allowance or doubtful-accounts logic in AR or billing | Required under PFRS 9 as well. |
| Receivable subsidiary records and aging | Ch5; Ch19 §49 | Compliant | `accountsreceivable/internal/ReceivableService.java:23,157`; billing statements of account | |
| Fines and penalties recognized | Ch5 §24 | Compliant | `ar.penalty-rules`, `bill.late-payment-penalty` (settings list in migrations); `accountsreceivable/internal/PenaltyService.java` | |
| Collections through banks (AAB/AGDB) reconciled to amounts due | Ch5 §41 | Compliant | `RemittanceService.java:27` | |
| Receipt of NCA, NCAA, CDC, TRA | Ch5 §38 | Not applicable to PCSO | No MDS, NCA or TRA objects or accounts | NGA-only. |
| Quarterly Report of Revenue and Other Receipts (FAR 5) | Ch5 §42 | Not applicable to PCSO | Revenue budget vs actual exists: `BudgetReports.java:211` | BFAR set; see Ch2 §14. |

## Ch 6: Disbursements, cash advances, petty cash, checks

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Documentary requirements per type of disbursement | Ch6 §9, §16, §21, §26, §31, §36, §55 | Partial | A payment request needs at least one attachment: `accountspayable/internal/PaymentRequestService.java:191`; user-defined validation rules on DV submit (systemconfiguration DataValidation) | No checklist per disbursement type (for example, cash advance for travel needs an itinerary and office order). |
| Taxes withheld on the DV and credited to Due to BIR | Ch6 §12; Ch5 §38(d) | Compliant | `accountspayable/internal/WithholdingTaxes.java:14-19`; `VoucherService.java:44` | Rates come from the `ap.withholding-taxes` table. |
| Remittance of taxes withheld (Due to BIR) | Ch6 §60 (NGA TRA) | Partial | No remittance process (search found none); paid as an ordinary DV | No schedule of Due to BIR per month for remittance (BIR 1601-EQ/0619-E). The TRA mechanism itself is NGA-only. |
| Cash advance only for a specific legal purpose, numbered, granted through a DV | Ch6 §14(a), (h) | Compliant | `accountsreceivable/internal/EmployeeAdvanceService.java:183-220` | |
| No additional cash advance until the previous one is liquidated | Ch6 §14(c), §25(b), §36(a)(2) | Gap | `requestAdvance` checks only that the employee is active, has a payee, and the amount, purpose and due date: `EmployeeAdvanceService.java:183-200`; no check on outstanding advances | Simple to add. This is a core COA control (COA Circ. 97-002). |
| Cash advance only to bonded officers, within the bond (except travel); no transfer of a CA between officers | Ch6 §14(d)-(g) | Gap | No bond data for employees (see Ch2) | |
| Cash advances by type (payroll, operating expenses, SDO, travel, PCF) with their own accounts and liquidation deadlines (payroll 5 days; travel 30/60 days after return) | Ch6 §15, §20, §25, §30 | Partial | One `CASH_ADVANCE/RECEIVABLE` role per fund: `EmployeeAdvanceService.java:208`; the due date is typed for each advance (`:197-200`); overdue tracking `:455,492` | The GOCC chart separates Advances for Operating Expenses, Payroll, SDOs, and to Officers and Employees. One account cannot split them, and deadlines are not derived from the type. |
| Liquidation with supporting documents; refund of excess with an OR; shortfall claimed by DV | Ch6 §25(b), §28 | Compliant | `EmployeeAdvanceService.java:259-310` (receipt reference per line, refund needs an OR number, excess refused with "claim through a separate voucher") | |
| Overdue cash advances monitored and demanded | Ch6 §14(b) | Compliant | `EmployeeAdvanceService.java:455`; demand letters `accountsreceivable/internal/LetterService.java` | |
| Budget charged when the advance is granted (ORS/BURS on the CA) | Ch6 §20-34; Ch3 | PCSO decision | Advance account listed in `ap.budget-exempt-accounts`; budget charged at liquidation (`EmployeeAdvanceService.java` class header) | Differs from GAM's obligate-at-grant. Defensible for a GOCC, but PCSO Budget must agree. |
| Per-officer subsidiary ledger of advances in the GL | Ch6 §22, §27; Ch19 §49 | Partial | Advance records per employee (`V3_4__ar_collections_employees.sql:42-66`); the GL receivable line carries no EMPLOYEE subledger (no `"EMPLOYEE"` subledger_type is posted anywhere) | The GL SL report cannot show advances by officer. |
| Payroll cash advances and payroll fund | Ch6 §15-19 | Not applicable to PCSO | No payroll in the code | Payroll is outside FAS. Confirm. |
| Petty cash on the imprest system; PCF = cash + unreplenished PCVs; replenishment charged to expense | Ch6 §35, §38 | Compliant | `cashmanagement/internal/PettyCashService.java:4-10,137-146,198-222` | |
| PCV ceiling (P15,000 per transaction unless COA allows more); no splitting; PCF not used for regular expenses | Ch6 §35(a) | Gap | `issue()` checks only the fund balance: `PettyCashService.java:148-163`; no `cash.*` setting exists in any migration | Needs a configurable ceiling, a rule for repeated same payee and day, and excluded accounts. |
| Replenish when at least 75% is used | Ch6 §35 | Partial | Balance shown in `FundView` (`PettyCashService.java:76-78`) | No threshold alert. |
| Year-end: unreplenished PCVs recognized as expense (credit Petty Cash if not replenished) | Ch6 §35(c); Ch19 §54 | Gap | Expense is posted only through the replenishment DV (`PettyCashService.java:198-222`); `YearEndService` does not handle PCF | Unreplenished PCVs at 31 Dec are missing from expense. |
| Cash overage or shortage of a disbursing officer | Ch6 §42-43 | Gap | None | |
| Cancelled checks: unreleased checks cancelled with approval and entries reversed; stale checks after a set period moved to a liability; replacement checks | Ch6 §44-45 | Partial | `CheckService.java:228-283`; `checks.stale-after-days` `CheckService.java:45,245` | No replacement flow tying a new check to the stale one's liability. |
| Disallowances booked when final and executory: Receivables-Disallowances/Charges; prior-year amounts to Accumulated Surplus | Ch6 §46-47 | Gap | Search found no disallowance handling; AR debtor types are only AGENT and EMPLOYEE (`V3_4__ar_collections_employees.sql:104,144`) | Manual JEV only, with no ND/NC register and no settlement tracking. |
| Overpayments set up as Due from Officers and Employees | Ch6 §48-49 | Partial | Manual JEV possible; employee receivables model only cash advances (`V3_4__ar_collections_employees.sql:42-66`) | |
| Unreleased checks at year end restored to cash against the liability, and reversed in the new year | Ch19 §56; Ch6 §44 | Gap | Check preparation credits cash at once (`CheckService.java:30-33`); unreleased checks appear only in the cash position (`CheckService.java:309-317`) | This applies to commercial checks, which PCSO uses. |
| LDDAP-ADA, eMDS, Cashless Purchase Card, TRA, NCA/NTA, Foreign-based agency CDC, direct payment | Ch6 §3-5, §50-62, §64-68 | Not applicable to PCSO | Supplier bank accounts note "LDDAP/ADA, check" (`V2_2__suppliers.sql:37`); EFT open as CL-040 | MDS-specific. Electronic payments to suppliers are handled under the TOR and CL-040. |
| Inter-Agency Transferred Funds (transfers to implementing agencies and their liquidation) | Ch6 §63 | PCSO decision | No module; charity flows depend on CL-047 (`L-clarification-register.md:56`) | Relevant if the Charity Fund transfers money to agencies or hospitals that must liquidate. |

## Ch 7: Financial instruments

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Cash and cash equivalents identified for the SCF | Ch7 §4; Ch19 §29 | Compliant | `fr.cash-accounts` `V4_8__financial_reporting_bases.sql:6` | |
| Receivables at amortized cost less impairment | Ch7 §8-10 | Gap | See Ch5 (no allowance) | |
| Investments (government securities, placements) at amortized cost, effective interest, impairment, derecognition; investment register | Ch7 §5-12 | Gap | No investment or placement objects in the code | Manual JEV only. PCSO funds normally hold placements. Confirm scope against the TOR. |
| Financial liabilities at amortized cost (loans, bonds payable) | Ch7 §13-17 | PCSO decision | Manual JEV | Only if PCSO borrows. |
| Derivatives and hedging | Ch7 §19-22 | Not applicable to PCSO | None | Confirm. |

## Ch 8: Inventories and semi-expendable property

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Perpetual inventory; Stock Card (supply) and Supplies Ledger Card (accounting) | Ch8 §9, §17 | Compliant | `inventory/internal/InventoryDocuments.java:78-81`; `inventory/internal/StockLedger.java` | |
| Cost formula: weighted average for interchangeable items; specific identification for non-interchangeable or project items | Ch8 §5-6 | Partial | `V4_1__inventory.sql:13` (FIFO or WEIGHTED_AVERAGE per category); `inventory/internal/Costing.java` | Weighted average is supported, specific identification is not. FIFO is allowed under PFRS, which governs inventory per the TOR. |
| Cost net of trade discounts and rebates | Ch8 §3 | Compliant | Invoice discounts `V4_3__inventory_movements.sql:103`; receipt at PO price `inventory/internal/ReceivingService.java` header | |
| Lower of cost and NRV (or current replacement cost); write-down and reversal | Ch8 §4, §7-8; Ch19 §51(e) | Gap | Stock adjustments must change quantity: `V4_3__inventory_movements.sql:53` (ck_sdocl_qty quantity <> 0); search found no NRV or write-down logic | A value-only write-down is impossible. PAS 2 requires it as well. |
| Expense recognized on issue | Ch8 §7 | Compliant | `inventory/internal/IssueService.java` header (Dr INVENTORY/EXPENSE / Cr INVENTORY/STOCK) | |
| PCF or emergency purchases charged directly to expense | Ch8 §9 | Compliant | PCV charged to an account `PettyCashService.java:148-160` | |
| Semi-expendable items below the threshold expensed on issue; accountability by ICS until return or relief | Ch8 §10-11 | Compliant | `fixedassets/internal/AccountabilityService.java:31,127,143`; threshold `fa.capitalization-threshold` `V4_4__fixed_assets.sql:300` | Threshold value not yet set (CL-078). Later COA rules (Circular 2022-004) are outside this volume. |
| Semi-annual physical count (RPCI) | Ch8 §13 | Compliant | `inventory/internal/CountService.java`; `InventoryDocuments.java:85` | The frequency is a process matter. |
| IAR, RIS and RSMI procedures | Ch8 §15-17 | Compliant | `ReceivingService.java`, `IssueService.java`; `InventoryDocuments.java:72-75` | |
| Stock records reconciled with the SLC and GL | Ch8 §9; Ch19 §49 | Compliant | `inventory/internal/InventoryAnalysis.java:28-33`; recovery check INV_BALANCE | |

## Ch 9: Investment property

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Investment property recognized at cost, cost model, transfers to and from owner-occupied property, derecognition gain/loss, disclosures | Ch9 §5-20 | Partial | Can be modelled as an FA class mapped to investment-property accounts, with reclassification between classes (`fixedassets/internal/AdjustmentService.java:40-41`); leased-out property links to the register (`V5_3__property_forms.sql:10`) | No investment-property type, no fair-value disclosure data, no transfer from inventory. |

## Ch 10: Property, plant and equipment (governing framework per the TOR)

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Capitalization threshold of P15,000 per item | Ch10 §4 | PCSO decision | `fa.capitalization-threshold` `V4_4__fixed_assets.sql:300`; checked at registration `fixedassets/internal/RegisterService.java:220,259` | Not set (CL-078). Grouped network assets (§4(a)) are not handled. |
| Cost includes directly attributable costs (freight, installation, site preparation) | Ch10 §5 | Partial | Cost = IAR value at PO price (`RegisterService.java:39-42`); extra costs only as an "improvement" (`AdjustmentService.java:36-39`) | |
| Non-exchange acquisitions (donation with or without condition, grants, inter-agency transfer in) at fair value | Ch10 §11-16 | Gap | Asset source can only be IAR or OPENING: `V4_4__fixed_assets.sql:60`; opening registration posts nothing (`RegisterService.java:43-44`) | Donated or transferred-in PPE would need an "opening" registration plus a manual JEV, with no condition or deferred-credit tracking. |
| Construction in progress and construction by contract | Ch10 §47 | Partial | CIP can be the source account of an improvement (`AdjustmentService.java:37-38`) | No CIP ledger per project and no capitalization of a finished CIP as a new asset. |
| Intra-agency transfer between offices moves cost, accumulated depreciation and impairment | Ch10 §14 | Compliant | `fixedassets/internal/TransferService.java` header | |
| Issue on PAR; Property Card, PPE Ledger Card, PTR | Ch10 §21, §42 | Compliant | `fixedassets/internal/PropertyDocuments.java:77-94` | |
| Repairs expensed; betterments and additions capitalized | Ch10 §23-26 | Compliant | `fixedassets/internal/RepairService.java:20-22`; `AdjustmentService.java:33-41` | |
| Straight-line monthly depreciation = (cost − residual) / life in months; Dr Depreciation / Cr Accumulated Depreciation | Ch10 §27(e), (k), (l) | Compliant | `fixedassets/internal/Depreciation.java` (monthly, last month takes what is left); `fixedassets/internal/DepreciationService.java` header | |
| Residual value at least 5% of cost | Ch10 §27(i) | PCSO decision | `asset_class.residual_percent` `V4_4__fixed_assets.sql:16,23` | PCSO approves this per class. |
| Useful lives per class within GAM ranges | Ch10 §27(f)-(g) | PCSO decision | `asset_class.useful_life_months` `V4_4__fixed_assets.sql:15`; CL-078 | |
| Depreciation starts in the month available for use if on or before the 15th, otherwise the next month | Ch10 §27(c) | Gap | Policy can only be SAME_MONTH or NEXT_MONTH: `fixedassets/internal/FaSupport.java:146-151`; applied to the delivery or acquisition date, not an available-for-use date: `RegisterService.java:225,306` | The GAM 15th-of-month rule cannot be set, and there is no available-for-use date field. |
| Land (and unrecognized heritage assets) not depreciated | Ch10 §27(b) | Gap | Every PPE class must have `useful_life_months > 0` and `residual_percent < 100`: `V4_4__fixed_assets.sql:23` | Land cannot be registered as non-depreciable PPE. |
| Depreciation continues while idle; stops at derecognition; fully depreciated items stay at cost | Ch10 §27(d), §40(a)-(b) | Compliant | `DepreciationService.java:120` (skips only disposed or expensed) | Lost assets keep depreciating until disposed. See loss row. |
| Significant parts depreciated separately (components) | Ch10 §27(m) | Partial | Parts can only be registered as separate assets | No parent/component link. |
| Annual review of useful life and residual value; change accounted for as a change in estimate | Ch10 §27(h), (j) | Gap | Life changes only through an improvement with an amount (`V6_1__asset_improvements_reclassification.sql:34`); residual revision not built (`fixedassets/internal/ImpairmentService.java:99-101`; CL-081) | |
| Impairment loss recognized | Ch10 §28 | Compliant | `ImpairmentService.java:28-33,92-117` | |
| Reversal of impairment | Ch10 §29; Ch19 §51(g) | Gap | `ImpairmentService.java:33` ("reversals are not built (CL-081)") | |
| Unserviceable PPE reported on IIRUP dropped from the books (Impairment Loss) | Ch10 §40(c)-(d) | Partial | IIRUP report `PropertyDocuments.java:109`; disposal posts gain or loss `fixedassets/internal/DisposalService.java` header | Marking an item unserviceable posts nothing until it is disposed. |
| Derecognition on disposal; gain or loss = proceeds − carrying amount | Ch10 §39 | Compliant | `DisposalService.java` header (removes cost, accumulated depreciation and impairment) | |
| Lost property: derecognize at carrying amount to Loss of Assets on the RLSDDP; receivable from the accountable officer at depreciated replacement cost against Other Deferred Credits; relief or payment | Ch10 §41 | Partial | LOST status plus disposal by an approved mode (`DisposalService.java:40`); RLSDDP report and register `PropertyDocuments.java:116,161` | No DRC computation, officer receivable, deferred credit or relief workflow. The memory notes "lost-property payment" as not built. |
| Annual physical count (RPCPPE) at 31 Dec; property found at station; missing items | Ch10 §38 | Compliant | `fixedassets/internal/PropertyCountService.java:28-31`; `PropertyDocuments.java:99-106` | |
| Property Card, PPELC and GL reconciled | Ch10 §42 | Partial | Both cards are printed from one register, so they agree by construction (`PropertyDocuments.java:89-94`) | No register-to-GL reconciliation report or recovery check. Only INV_BALANCE exists, for inventory. |
| Heritage, infrastructure and reforestation assets | Ch10 §30-37 | Not applicable to PCSO | None | Confirm that PCSO holds none. |
| PPE disclosures (classes, movements, depreciation) | Ch10 §48 | Partial | Lapsing schedule `PropertyDocuments.java:138`; asset master list `:146` | No notes output (see Ch19). |

## Ch 11: Agriculture

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Biological assets and agricultural produce at fair value less costs to sell | Ch11 | Not applicable to PCSO | None | PCSO has no agricultural activity. |

## Ch 12: Intangible assets

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Intangibles (software, licences) recognized at cost; finite life amortized with residual usually nil; indefinite life not amortized but tested for impairment yearly; derecognition gain/loss; disclosures | Ch12 §4-17 | Gap | Search found nothing on intangibles or amortization in the code; FA class kinds are only PPE and SEMI_EXPENDABLE (`V4_4__fixed_assets.sql:14`) | A finite-life intangible could be faked as a PPE class. Indefinite life is impossible (life must be > 0). PCSO's lottery and IT systems make this relevant. |

## Ch 13: Leases

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Lease records (lessor and lessee) with terms | Ch13 §9 | Compliant | `fa.lease` `V5_3__property_forms.sql:3-26`; report `fixedassets/internal/PropertyForms.java:264-275` | |
| Lease classification (finance or operating); finance lease asset and liability, interest; lessor receivable; straight-line operating lease income or expense | Ch13 §5-8 | Gap | The register carries no accounting; rentals are not billed or paid from it (CL-088(c)) | PCSO applies PFRS 16 (TOR: PFRS), which also needs right-of-use and lease-liability schedules. PCSO to confirm the standard. |

## Ch 14: Service concession arrangements (grantor)

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Service concession asset and liability | Ch14 | Not applicable to PCSO | None | Confirm that PCSO is not a PPP grantor. Lottery equipment leases fall under leases. |

## Ch 15: Interests in joint ventures

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Equity method or proportionate accounting for JV interests | Ch15 | Not applicable to PCSO | None | Confirm. Agents and STL operators are receivables, not JVs. |

## Ch 16: Foreign exchange

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Initial recognition at the spot rate, keeping the foreign amount | Ch16 §3 | Compliant | `V5_6__foreign_currency.sql`; `accounting/internal/ExchangeRateService.java` (approved rates) | |
| Monetary items at the closing rate; differences to surplus or deficit; non-monetary items at historical rate | Ch16 §4-6; Ch19 §51(i) | Compliant | `accounting/internal/FxRevaluationService.java:34-37`; `acct.fx-revaluation-exclusions` | |

## Ch 17: Borrowing costs

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Borrowing costs expensed (benchmark) or capitalized on qualifying assets | Ch17 | Not applicable to PCSO | None | Confirm that PCSO has no borrowings. If it does, expensing by JEV works, but capitalization is not supported. |

## Ch 18: Provisions, contingent liabilities and contingent assets

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Provisions recognized and measured, reviewed at each reporting date; contingencies disclosed | Ch18 §3-9 | Partial | Manual JEV against chart accounts only | No register of provisions or cases (for example litigation) to drive the review and the disclosure. |

## Ch 19: Financial reporting, adjustments, year-end closing, policies, estimates and errors

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Statements of Financial Position, Financial Performance, Changes in Net Assets/Equity and Cash Flows | Ch19 §5, §15-29 | Compliant | Layouts as data, approved before use: `V2_4__financial_reporting.sql:7-31`; basis BALANCE/ACTIVITY/CASH_FLOW `V4_8__financial_reporting_bases.sql:3`; line bases OPENING/ACTIVITY/CLOSING/CASH_FLOW `financialreporting/internal/StatementLayout.java:25` | Formats are a PCSO/COA decision (CL-010). No layout is seeded. |
| Statement of Comparison of Budget and Actual Amounts as part of the set | Ch19 §5, §21 | Gap | No SCBAA; the budget is outside the GL layouts (see Ch3 partial) | |
| Notes to the FS (policies, required disclosures in every chapter) | Ch19 §29-32 | Gap | No notes generation or disclosure schedules (search found none) | Prepared outside the system. Schedules exist for PPE (lapsing), AR and AP aging. |
| Comparative information | Ch19 §12 | Compliant | `financialreporting/internal/StatementService.java:167-191` (up to 4 prior years) | |
| Interim (quarterly) statements without posting closing entries | Ch19 §14, §57 | Compliant | Run by period `StatementService.java:158` | |
| Cash flows from operations by the direct method | Ch19 §23-24 | Compliant | CASH_FLOW basis, direct by counterpart (`StatementLayout.java` class doc); `fr.cash-accounts` | |
| Monthly, quarterly and annual TB; pre-closing and post-closing TB; SL schedules | Ch19 §47-49, §58 | Compliant | `LedgerReports.java:60-69`; `JournalReports.java:251`; `JournalReports.java:145` | |
| Adjusting entries for accrued and deferred items; reversal | Ch19 §50-53 | Compliant | `auto_reverse_on` `V2_0__accounting.sql:138`; `accounting/internal/AutoReversalJob.java:17`; prepaid and accrued schedules `accountspayable/internal/ExpenseScheduleService.java:46-53` | |
| Adjustment period after the year end, for events after the reporting date | Ch19 §33-35 | Compliant | `accounting_period.kind ADJUSTMENT` `V2_0__accounting.sql:77`; `accounting.adjustment-periods` `V2_0__accounting.sql:287` | |
| Year-end adjustments listed in §51 (PCF, unreleased checks, impairment, inventory write-down, impairment reversal, depreciation, FX) | Ch19 §51 | Partial | Depreciation and FX are built; PCF, unreleased checks, receivable impairment, inventory write-down and impairment reversal are Gaps (rows above) | |
| Closing entries: revenue and expenses to Revenue and Expense Summary, then to Accumulated Surplus/(Deficit) | Ch19 §57 | Partial | One closing journal straight to `accounting.year-end-equity-account`: `accounting/internal/YearEndService.java:135-175`; key `V2_3__year_end_recurring.sql:61` | The net effect is the same, but there is no R&E Summary step. The equity account is not set yet (PCSO decision). |
| Changes in accounting policy or estimate applied and disclosed (retrospective or prospective) | Ch19 §36-41 | Partial | Prospective changes are possible through versioned settings and posting rules | No retrospective restatement mechanism (see next row). |
| Prior period errors: retrospective restatement of comparatives; current correction through Accumulated Surplus; disclosure | Ch19 §42-46 | Gap | A closed year accepts no posting (`YearEndService.java` class doc); comparatives come from booked balances (`StatementService.java:181-187`); no prior-period-adjustment flag | A current-year JEV to Accumulated Surplus is possible, but the comparative cannot be restated and there is nothing to drive the disclosure. |
| Submission deadlines | Ch19 §60 | Not applicable to PCSO | — | A process obligation, not a system function (GAM's NGA deadlines). |

## Ch 20: Consolidated and separate financial statements

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Combining branch and office books with reciprocal accounts eliminated | Ch20 §8 | Compliant | `accounting/internal/InterBranchService.java:33-35` (reciprocal accounts, consolidated TB) | Consolidation with controlled entities (PCSO subsidiaries, if any) is not in scope. |

## Ch 21: Bank reconciliation

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Monthly BRS per bank account by the adjusted balance method | Ch21 §4 | Compliant | `bankreconciliation/internal/ReconService.java:160-185` | |
| Outstanding checks, deposits in transit, unbooked bank debits and credits | Ch21 §2, §8 | Compliant | `ReconService.java:166-178` | |
| JEV for every reconciling item that needs adjustment | Ch21 §6, §9 | Partial | Unbooked bank items are listed; "BOOKED" needs only a free-text note: `ReconService.java:117-121` | No JEV is drafted from the recon, and the note is not linked to a journal. |
| Opening balances equal the previous BRS; prior unadjusted items carried forward; reviewed and approved | Ch21 §8 steps 2-4 | Compliant | Kept reconciliations with approval (`ReconService.java:188-210`); lines locked after approval (`:139-143`) | |
| BRS within 10 days of receiving the statement; submitted within 20 days | Ch21 §5, §7 | Partial | No due-date tracking or alert | Process matter. |
| Reconciliation of MDS accounts and NCAs | Ch21 §8 | Not applicable to PCSO | No MDS accounts | |

## Ch 22: Illustrative accounting entries

| Requirement | GAM ref | Status | Evidence | Note |
|---|---|---|---|---|
| Entries per transaction type using RCA accounts | Ch22 | PCSO decision | Accounts come from approved posting rules `V2_5__posting_rules.sql:4`; GOCC chart `docs/samples/coa-chart/chart-of-accounts-2019.csv` | Every posting event (CASH_ADVANCE/RECEIVABLE, FA/…, INVENTORY/…) needs PCSO-approved rules. GAM's NGA entries (MDS, Subsidy from NG) do not carry over to the GOCC chart. |
| Accounting entries reproduce the GAM illustrations for supported events | Ch22 | PCSO decision | Same as above | Verify during UAT once rules are approved. |

---

## Prioritized list of real gaps

Priority mixes COA audit exposure (things auditors cite every year), how often the case arises at PCSO, and whether the TOR makes GAM binding (PPE).

1. **Cash advance controls** (Ch6 §14(c)-(g), §25(b)). The system does not refuse a new advance while one is unliquidated, does not record bonds for accountable officers, cashiers or PCF custodians, and uses a single advance account per fund with typed-in deadlines. Fix: block when an advance is OUTSTANDING (`EmployeeAdvanceService.java:183-200`); add an advance type that drives the posting-rule subtype and liquidation days; add bonds with an amount check; post the EMPLOYEE subledger.
2. **PPE depreciation rules that cannot be configured** (Ch10 §27(b), (c), (h)-(j); binding under the TOR). Missing: the 15th-of-month start based on an available-for-use date (`FaSupport.java:146-151`); non-depreciable land (`V4_4__fixed_assets.sql:23` forces life > 0); revision of useful life and residual value as a change in estimate; impairment reversal (`ImpairmentService.java:33`).
3. **PPE acquisitions other than purchase** (Ch10 §11-16, §47). Donations and grants (with conditions or deferred credits), inter-agency transfers in, and finished CIP have no posting path (`V4_4__fixed_assets.sql:60` source IAR/OPENING only).
4. **Lost property accountability** (Ch10 §41). Missing: Loss of Assets on the RLSDDP, the officer receivable at depreciated replacement cost against Other Deferred Credits, and relief or payment. Also, depreciation of lost items should stop.
5. **Dishonored checks and cashier overage/shortage** (Ch5 §32-36; Ch6 §42-43). Deposited ORs cannot be cancelled (`CollectionService.java:304-305`), and there is no NDC, drawer receivable or redemption. There is no cash-count process for collecting or disbursing officers.
6. **Year-end adjustments** (Ch19 §51, §54, §56). Unreplenished PCVs are not expensed. Unreleased commercial checks are not restored to cash. These two are recurring COA findings.
7. **Allowance for impairment of receivables** (Ch5 §9; Ch7 §10). There is no allowance computation or posting, which PFRS 9 also requires.
8. **Petty cash limits** (Ch6 §35(a)). Missing: a per-PCV ceiling (P15,000 or the COA-authorized amount), an anti-splitting check, excluded expense types, and a 75% replenishment alert (`PettyCashService.java:148-163`).
9. **Disallowances and overpayments register** (Ch6 §46-49). There is no ND/NC tracking or Receivables-Disallowances/Charges subledger, and AR debtor types are only AGENT and EMPLOYEE.
10. **Inventory write-down to NRV or replacement cost** (Ch8 §4, §7-8; also PAS 2). Adjustments require a quantity change (`V4_3__inventory_movements.sql:53`).
11. **Intangible assets** (Ch12). There is no class kind or amortization. Indefinite-life intangibles are impossible.
12. **Budget documents** (Ch3 §19-30). There is no numbered BURS/ORS certified by the budget officer and printed on the DV, and no SCBAA with original and final budget and reconciliation to the cash flow statement. MFO/PAP coding is absent. Check the GOCC/DBM requirement with PCSO before building.
13. **Prior-period errors and restatement** (Ch19 §42-46), and **Notes to the FS** (Ch19 §29-32). Comparatives cannot be restated, and nothing gathers the disclosures.
14. **Lease accounting** (Ch13; PFRS 16 under the TOR). The lease register exists but has no lease liability, ROU asset, interest or straight-lining. Check the applicable standard with PCSO.
15. **Investments register** (Ch7 §5-12). There is no amortized-cost or effective-interest subledger for placements and securities. Confirm TOR scope.
16. **Smaller items**:
    - no CRJ, CDJ or CkDJ in journal format (Ch2 §12);
    - no PPE register-to-GL reconciliation (Ch10 §42);
    - no BRS-to-JEV link or BRS deadline (Ch21 §5-7);
    - no next-banking-day deposit alert or RCD form (Ch5 §39-40);
    - no replacement-check flow for stale checks (Ch6 §44);
    - no documentary-requirements checklist per disbursement type (Ch6 §9);
    - no Due to BIR remittance schedule.

**Open PCSO decisions blocking full compliance even where the mechanism exists:**
- capitalization threshold, useful lives and residual percentages (CL-078);
- the depreciation start policy;
- the year-end equity account;
- statement layouts and chart (CL-010);
- expense classes;
- posting rules for every event;
- whether cash advances are obligated at grant;
- IATF/charity transfer flows (CL-047).
