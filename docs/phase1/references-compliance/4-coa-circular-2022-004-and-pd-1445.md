# Compliance review: COA Circular 2022-004 (+ Annexes A.1–A.10, B) and PD 1445

Read-only review of `/home/glenn/Documents/FAS`, 2026-11-20. Every finding below was checked in the code or a migration. None was inferred from a class name alone.

**Path abbreviations.** `J/` = `backend/src/main/java/ph/gov/pcso/fas/`. `FA/` = `J/fixedassets/internal/`. `M/` = `backend/src/main/resources/db/migration/`. `L` = `docs/phase0/L-clarification-register.md`.

**Status meanings**
- **C**: Compliant.
- **P**: Partial.
- **G**: Gap.
- **N/A**: Not applicable (reason given).
- **PCSO**: PCSO decision. The rule leaves a value or policy for PCSO to set or confirm.

---

## 1. COA Circular 2022-004 (31 May 2022)

### 1.1 What it is and whether it applies

**Subject.** The circular implements Sec. 23, General Provisions, of the FY 2022 GAA (RA 11639). It raises the capitalization threshold from ₱15,000 to ₱50,000. Tangible items that meet the PPE definition but cost less than ₱50,000 each are **semi-expendable property**.

**What it prescribes:**
- the accounting for semi-expendable property;
- a transitional retrospective reclassification;
- a low-valued / high-valued split, with ₱5,000 as the cut-off;
- accountability rules: ICS renewal and the end of accountability;
- loss accounting;
- 10 forms (Annex A.1–A.10);
- the receipt, issue, transfer, return and disposal procedures (Annex B).

**Coverage (§2.0).** The circular covers NGAs, LGUs **and Government Corporations**. It therefore applies to PCSO as a GOCC.

**Relevance to the FAS.** It is directly relevant to the `fixedassets` module (with `inventory` and `procurement` for the IAR side). Most of the forms are system outputs, and the accounting entries are posting-rule events.

### 1.2 Requirements table

| # | Requirement (ref) | Status | Evidence / remark |
|---|---|---|---|
| 1 | Items below ₱50,000 that meet the PPE definition are semi-expendable; the threshold applies per item (§3.1, §4.1) | **C / PCSO** | Configurable threshold `fa.capitalization-threshold` (M/V4_4__fixed_assets.sql:300; FA/FaSupport.java:50,142). Registration refuses a PPE class below it and a semi-expendable class at or above it (FA/RegisterService.java:259-269, applied at :220 for IAR and :297 for opening). **Not seeded.** PCSO must set 50000 (L CL-078(a)). It is effective-dated, so PCSO must key one value effective from the earliest date, not 15,000 for years before 2022 (§4.2 is retrospective). |
| 2 | Semi-expendables are recorded as inventory on receipt and expensed on issue (§4.16, Annex B I.5–7, II.11–12) | **C** | The asset is registered from the IAR (`source IAR`, M/V4_4:57). Issue on an ICS posts Dr `FA/SEMI_EXPENSE` / Cr `FA/ASSET` per class (FA/AccountabilityService.java:30-32, 131-163). PCSO maps the accounts. A voided ICS reverses the expense. **Design difference:** the expense posts per ICS, not from a monthly RSPI-consolidated JEV. The result is the same (CL-078(d) asks PCSO to confirm). |
| 3 | Semi-expendables are not depreciated (§4.16) | **C** | Depreciation skips non-PPE classes (FA/DepreciationService.java:237). |
| 4 | Semi-expendables are subject to impairment; the SPLC/IIRUSP carry accumulated impairment (§4.16, A.2, A.10) | **G** | Impairment refuses non-PPE: "Only PPE is impaired" (FA/ImpairmentService.java:82-83). Unissued semi-expendables in storage, which are still on the books, cannot be impaired. |
| 5 | Transitional: issued items of ₱15k–<₱50k now on PPE books are charged to Accumulated Surplus or Retained Earnings, and their accumulated depreciation and impairment are closed (§4.3a-b, 4.6) | **PCSO / P** | No reclassification from PPE to semi-expendable: "semi-expendable items are not reclassified to or from PPE" (L CL-098(b); FA/AdjustmentService.java). It can only be handled at data conversion (opening registration in a semi-expendable class) plus a manual JEV. PCSO must also decide whether it is a commercial or non-commercial GC, which sets the equity account (§4.3a i/ii). |
| 6 | Transitional: unissued items of ₱15k–<₱50k are reclassified to semi-expendable accounts; existing PARs serve as ICS (§4.3c, 4.4, 4.5) | **P** | Same constraint as row 5: conversion only. The opening registration path exists (FA/RegisterService.java:297). |
| 7 | Classify semi-expendables as low-valued (≤₱5,000) or high-valued (₱5,000–<₱50,000) (§4.8) | **G** | No such category, configuration key or field anywhere in `fixedassets`. A grep for low-/high-valued, SPLV and SPHV finds nothing. |
| 8 | Accountability for low-valued items ends at the end of the useful life or on return; for high-valued items only on return or approved relief (§4.9, 4.10, 4.11) | **G** | No rule tied to value category or useful life. An ICS line is released only by return, transfer or disposal (FA/TransferService.java:30-32; `released_on`, M/V4_4:129). |
| 9 | A low-valued ICS is automatically cancelled when the estimated useful life expires (§4.10) | **G** | No job or alert (only warranty, insurance and lease alerts: FA/PropertyAlerts.java:10). |
| 10 | No new item of the same nature before the useful life expires or the ICS is cancelled, unless justified (§4.10) | **G** | No check in FA/AccountabilityService.java:create (lines 78-118). |
| 11 | The ICS is renewed every 3 years or when the custodian changes (§4.1) | **P** | A change of custodian issues a new ICS through the transfer (FA/TransferService.java:226). **No 3-year renewal or alert.** |
| 12 | Separate ICS control numbers for low- and high-valued items (SPLV-yyyy-mm-nnnn / SPHV-…) (§4.14, Annex B II note 2) | **G** | There is one `ICS` series (FA/FaSupport.java:39), allocated with scope FUND and ORG_UNIT only (FA/AccountabilityService.java:132-133). The number format is configurable, but there is no way to split by value category. |
| 13 | The agency sets the estimated useful life of each semi-expendable, subject to COA post-audit (§4.12-4.13) | **P / PCSO** | The class and asset carry `useful_life_months`, but it is **optional** for semi-expendables (the CHECK only applies to PPE: M/V4_4:23). The ICS prints it (FA/PropertyDocuments.java:83,185). PCSO sets the lives (CL-078(a)). It should be made mandatory for semi-expendable classes. |
| 14 | Acquisition follows RA 9184 (§4.15) | **N/A** | Procurement law. The FAS records the PR, PO and IAR but does not run the procurement process. |
| 15 | A lost **unissued** item is derecognized on the RLSDDSP: Dr Loss of Assets / Cr semi-expendable inventory at carrying amount (§4.18) | **P** | A lost item can only be derecognized through a **disposal** of an asset with status LOST: Dr `FA/DISPOSAL_LOSS` / Cr `FA/ASSET` (FA/DisposalService.java:30-41,202-207). PCSO can map DISPOSAL_LOSS to "Loss of Assets". Reporting LOST posts nothing (FA/RegisterService.java:360-386). The entry is therefore not triggered by the RLSDDSP. |
| 16 | If no relief request is filed within 30 days of the RLSDDSP: Dr Due from Officers and Employees / Cr Other Deferred Credits, reversed when relief is granted (§4.18, PD 1445 s.73) | **G** | Not built: "relief from accountability and payment for lost property … are not built" (L CL-078(i); docs/phase1/increment-16.md:17). |
| 17 | A lost **issued** item: Dr Due from Officers / Cr Other Deferred Credits at **current replacement cost** (§4.19, A.9 H-I) | **G** | No replacement-cost capture and no entry. Issued semi-expendables are already expensed, so nothing posts. |
| 18 | A.1 Semi-expendable Property Card (SPC): per class, **by fund cluster**, with receipt, issue/transfer/disposal and balance | **P** | `SEMI_EXPENDABLE_PROPERTY_CARD` (FA/PropertyDocuments.java:128-132) over FA/PropertyForms.java:214-260. Per class, but **not filtered by fund cluster** (the query has no fund condition). Transfers between custodians do not appear (only ACQUIRED, ISSUED, RETURNED, DISPOSED, VOIDED). |
| 19 | A.2 SPLC: UACS object code, accumulated impairment, adjusted cost, repair history; by fund cluster | **P** | `SEMI_EXPENDABLE_LEDGER_CARD` (FA/PropertyDocuments.java:133-137) reuses the SPC data (`this::semiCard`). It has **no UACS code, impairment, adjusted cost or repair columns** and no fund filter. The PPE ledger card does have the repair and impairment columns (FA/PropertyDocuments.java:94-98), so the data exists. |
| 20 | A.3 Inventory Custodian Slip: entity, fund cluster, ICS no., qty, unit, unit and total cost, description with serial, item no., estimated useful life; received from / by; 2 copies | **C** | `INVENTORY_CUSTODIAN_SLIP` fields (FA/PropertyDocuments.java:81-84). Mixed kinds and funds are refused (FA/AccountabilityService.java:109-111). End-user acceptance is recorded (`received_by_name`, M/V4_4:111). Copies come from `copyLabel`. |
| 21 | A.4 RegSPI: per class, by fund cluster, with sheet no., ICS/RRSP no., estimated useful life, issued, returned, **re-issued**, disposed, balance and amount; sequential ICS to detect missing ones | **P** | `REGSPI` (FA/PropertyDocuments.java:124-127, 399-422). **Useful life is printed blank** (`"usefulLife", ""` at :406). There is no re-issued column, no disposed rows (only issues and returns are added), no class or fund filter, and the balance is per row, not a running balance. Sequential numbering is guaranteed, and voided numbers stay on record (numbering service; FA/FaEntities.java:701). |
| 22 | A.5 Inventory Transfer Report: ITR no. yyyy-mm-nnnn; from/to accountable officer, agency and fund cluster; transfer type (donation, reassignment, relocate, others); ICS no./date; condition; reason; approved, released and received by; 4 copies; transfers to another entity | **P** | Semi-expendable transfers print on the **PTR** template, titled PTR (FA/PropertyDocuments.java:85-88, 200-224). Fund cluster is printed blank (:211). Donation and relocate are always false (:215-217). There is no ICS no./date column. Transfers are employee-to-employee or return only, with **no transfer to another agency** (FA/TransferService.java:79-100). The number format is configurable (`PROPERTY_TRANSFER` series). |
| 23 | A.6 Receipt of Returned Semi-expendable Property (RRSP), numbered yyyy-mm-nnn; cancel the ICS immediately on return (Annex B III.10-14) | **C** | A RETURN transfer releases the ICS line (FA/TransferService.java:30-32). The `RRSP` report is in FA/PropertyForms.java:208, 402. The number format is configurable (PCSO). |
| 24 | A.7 Report of Semi-expendable Property Issued (RSPI) at least weekly, from the ICS: RC code, property no., unit, qty, unit cost, amount; certified; posted to the SPLC | **C** | `RSPI` (FA/PropertyDocuments.java:120-123; FA/PropertyForms.java:184-188) for any period. Recognition is automatic on the ICS (row 2). |
| 25 | A.8 RPCSP: annual, by fund and type, per accountable officer; balance per card vs count; shortage/overage; certified, approved and witnessed; reconciled with the SPLC, SPC and RegSPI | **C** | Count service and approval workflow `FA_COUNT` (FA/PropertyCountService.java:28; M/V4_7__property_completion.sql:53,121,133). The `RPCSP` template has per-card, per-count and shortage quantity and value (FA/PropertyDocuments.java:104-108). |
| 26 | A.8 F: submit the RPCSP to the COA auditor by **31 July and 31 January** | **P** | Report available. **No submission calendar or alert** (no AlertSource for counts; FA/PropertyAlerts.java:10). |
| 27 | A.9 RLSDDSP within **30 days**: police notified, station and date; ICS no./date; status; circumstances; government ID; notarized; 4 copies | **P** | The `RLSDDP/RLSDDSP` template has lost, stolen, damaged and destroyed flags, circumstances and rows (FA/PropertyDocuments.java:116-119; FA/PropertyForms.java:99-118, built from status events). **No police, ICS-reference, ID or notarial fields, and no 30-day monitoring.** |
| 28 | A.10 IIRUSP: inventory (cost, impairment, carrying amount) and inspection and disposal (sale, transfer, destruction, appraised value, OR no. and amount); requested under s.79 PD 1445 | **C** | `IIRUP` with kind=SEMI_EXPENDABLE (FA/PropertyDocuments.java:109-115; FA/PropertyForms.java:122-153). Disposal modes are PCSO-configured (`fa.disposal-modes`, M/V4_4:298). Sale proceeds post a gain (FA/DisposalService.java:30-36). |
| 29 | Annex B I: delivery, DR, IAR, inspection, acceptance; IAR copy to Accounting for the JEV and SPLC; DV with IAR, DR, PO and PR attached | **C** | IAR inspection and acceptance in `inventory/ReceivingService` (rejection voids the number: J/inventory/internal/ReceivingService.java:240-261). Three-way match against accepted receipts (J/accountspayable/internal/MatchRules.java:11-14; InvoiceMatchService.java:44-47). |
| 30 | Annex B II: RIS approved by the head; stock check; ICS issued and RegSPI updated; copy of the ICS and summary of ICS issued and cancelled to the Resident Auditor on request | **P** | ICS issue and the ICS register (`ICS_REGISTER`, FA/PropertyDocuments.java:152-153), with AUDITOR read access (`fa:read`, M/V4_4:259). The ICS is **not linked to an RIS** (the RIS controls in `inventory` cover stock items). There is no "cancelled ICS" summary beyond the void status. |
| 31 | Annex B III: re-issue of returned serviceable items on a new ICS; disposal through the IIRUSP and JEV for proceeds | **C** | Returned items go back IN_STORAGE and can be issued again. Disposal is in FA/DisposalService.java. |
| 32 | Forms carry Entity Name and Fund Cluster in UACS format | **P** | Fund cluster = FAS fund code (OPERATING, CHARITY, PRIZE: M/V1_2__organization.sql). It is printed on the ICS and PAR, but blank on the ITR/PTR (row 22). The UACS mapping of fund codes is not modelled. |

---

## 2. Presidential Decree 1445 (Government Auditing Code)

Sections that only describe COA's own organization, jurisdiction or powers (ss. 5–27, 30–32, 36, 38, 40–42, 45–62, 125–131) set no requirement the FAS can meet. They are listed together in §2.9.

### 2.1 Policy and fundamental principles (ss. 2, 4)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 1 | s.4(1), s.84(1): no payment except under an appropriation (for a GOCC: the approved Corporate Operating Budget) | **C / PCSO** | Budget ledger through PR (pre-commitment), PO (commitment), DV (actual) and paid (disbursed): J/procurement/internal/PurchaseRequestService.java:208,261; PurchaseOrderService.java:236,301; J/accountspayable/internal/VoucherService.java:289,377,431,554. HARD mode refuses unless an approved override exists; SOFT mode allows an excess with a reason (J/budget/internal/BudgetControl.java:121-145). **PCSO decision:** SOFT mode and overrides allow payment beyond the budget. PCSO should set HARD (CL on control mode). `ap.budget-exempt-accounts` (VoucherService.java:57) must be limited to non-expense accounts. |
| 2 | s.4(2): funds and property used solely for public purposes | **N/A** | A judgement on substance. Supported indirectly by approvals (row 5). |
| 3 | s.4(3), s.84(2), s.66: trust funds spent only for their purpose | **P** | Funds are separate accounting entities: a journal must balance per fund (J/accounting/internal/JournalRules.java:79-85). Budgets are per fund. There is no rule restricting a trust or special fund (e.g. Charity, Prize) to approved purposes or accounts beyond its budget lines. |
| 4 | s.4(4)-(5), s.91: disbursements bear the approval of the proper officials, and payment only on specific approval by the head or authorized representative | **C / PCSO** | Configurable maker-checker workflow (`AP_DV`, VoucherService.java:52; the workflow engine refuses the same person: J/workflow/internal/WorkflowEngine.java:147). Approvers are printed on the DV through the document trail (J/documents/internal/DocumentSignatories.java:33). Approval limits and steps are PCSO-configured. |
| 5 | s.4(6): claims supported with **complete documentation** | **P** | Scanned supporting documents attach to the Request for Payment (J/accountspayable/internal/PaymentRequestService.java:165-173). Three-way match against the PO and accepted IAR for goods. **No configurable checklist of required documents per claim type that blocks DV approval**, and no attachments on the DV itself. |
| 6 | s.4(7)-(8), s.112, s.121(2): laws and GAAP followed; statements from official records | **C / PCSO** | Double entry GL, account mapping through PCSO-approved posting rules (G §4), and financial statements from the ledger. |

### 2.2 Receipts and deposits (ss. 63–71)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 7 | s.63: money and property received are booked at acquisition cost or appraised value | **C** | The asset stores `acquisition_cost` (M/V4_4:37). Opening items can be entered at appraised value. |
| 8 | s.64: collecting officers designated; reports of collections to the auditor | **C** | Collector and cashier separated (SOD-03) (J/cashmanagement/internal/CollectionService.java:29-35). Collections and deposits register (docs/technical/reports.md:308-320). |
| 9 | s.67(3): no encashment of private checks from collections | **N/A** | A cashier's conduct. The system has no encashment function. |
| 10 | s.68: an official receipt issued immediately, officially numbered, in custody | **C** | The receipt is numbered from the `RECEIPT_SERIES` per fund and office (CollectionService.java:253). Cancellation needs approval, and the number stays void (:29-35). |
| 11 | s.69: deposit collections **intact**, no later than the next banking day | **P** | A deposit moves whole undeposited receipts of one fund (CollectionService.java:32, 355), with a list of undeposited receipts (J/cashmanagement/internal/CashController.java:196). **No ageing or alert for receipts not deposited by the next banking day.** |
| 12 | s.71: Creditors' Unclaimed Balances | **N/A** | An account kept in COA's books. Prize forfeiture is handled separately (J/revenueallocation/internal/Prizes.java:142). |

### 2.3 Custody, loss and transfer of funds and property (ss. 72–80)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 13 | s.72: note loss, shortage or damage when receiving from a carrier | **C** | IAR inspection records rejection and partial acceptance (ReceivingService.java:240-261). |
| 14 | s.73: notify immediately, apply for relief **within 30 days**; no credit without it | **G** | Status LOST/STOLEN plus the RLSDDSP report exist (FA/RegisterService.java:360-386). **Relief requests, 30-day tracking and the related entries are not built** (L CL-078(i)). |
| 15 | s.74: monthly depository reports reconciled with the books | **C** | Bank reconciliation (J/bankreconciliation/internal/ReconService.java:23-28). |
| 16 | s.75, s.77: transfer of funds or property between officers on an itemized invoice and receipt that supports the clearance | **P** | Property: the PTR/ITR is itemized and approved (FA/TransferService.java), and the employee's property inventory form is available (`PROPERTY_INVENTORY_FORM`, FA/PropertyDocuments.java:141). **No clearance (money and property accountability) for outgoing officers.** Fund transfers are between bank accounts (`FundTransferService`), not between accountable officers. |
| 17 | s.76: property transferred to other agencies without cost or at appraised value | **P** | Only through a PCSO-configured disposal mode such as "transfer" (FA/DisposalService.java, `fa.disposal-modes`). There is no inter-agency transfer document or JEV copy (see C2022-004 row 22). |
| 18 | s.78: custodian or committee for an absconding, deceased or incapacitated officer; inventory of their property | **P** | The accountability inventory per officer and the transfer to a designated custodian exist. There is no dedicated procedure or cash count. |
| 19 | s.79: unserviceable property inspected, then destroyed or sold at auction, in the auditor's presence | **C** | IIRUP/IIRUSP with certification blocks, approved disposal with mode, proceeds and OR (FA/PropertyForms.java:122-153; FA/DisposalService.java). The witnessing happens outside the system. |
| 20 | s.80: an accountable officer's final report on ceasing duty; balance deposited | **P** | The officer's property inventory form exists. There is no final report or clearance workflow. |

### 2.4 Disbursements (ss. 84–100)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 21 | s.85: no contract without an appropriation whose free balance covers it | **C / PCSO** | The PO commits the budget with an availability check (PurchaseOrderService.java:236,301). Subject to HARD mode (row 1). |
| 22 | s.86: an accounting official certifies funds available, attached to the contract; the sum is reserved | **P** | Reservation: yes (commitment stage). **No printed certificate of availability of funds (CAF) or ORS/BURS**: grep finds no such document type. |
| 23 | s.88: no advance payment; payment only after a certificate that goods or services were delivered, inspected and accepted | **P** | Goods on a PO are invoiced only up to accepted, uninvoiced IAR quantities (MatchRules.java:11-14,59). **Direct DVs (no PO) need no certificate of acceptance**, and there is no rule preventing prepayment. This relies on the approvers. |
| 24 | s.89: cash advance only for a specific purpose; liquidated promptly; **no new advance until the previous one is settled** | **G** (third clause) | Purpose and liquidation due date are required, and the liquidation is approved (J/accountsreceivable/internal/EmployeeAdvanceService.java:183-218, 264-304). **`requestAdvance` does not check for an outstanding unliquidated advance of the same employee** (lines 183-218). This is a penal provision (s.128). |
| 25 | s.92: checks drawn by designated officers; **no member of the accounting or internal control unit may sign** | **P / PCSO** | Two signature levels with dedicated roles (`chk:check:sign1/2`, M/V3_1__payables_checks.sql:146-167). The preparer cannot sign, and the two signers must differ (J/checkmanagement/internal/CheckEntities.java:176-193). There is a toxic-role engine (J/identity/internal/GrantService.java:25; SodConflict.java:10), but the seeded conflicts are only preparer vs signatory. **Accountant or auditor vs signatory is not seeded**, and the matrix has no admin UI (CL-008). |
| 26 | s.93: checks payable directly to the creditor or the disbursing officer | **C** | The check payee is the DV payee (J/checkmanagement/internal/CheckService.java:169). |
| 27 | s.94: COA countersignature | **N/A** | Not practised. The second signature level covers the countersignatory role. |
| 28 | s.96: lost or destroyed checks: duplicate after an indemnity bond | **P** | Only an unreleased check can be cancelled (with approval). **A released check that is lost cannot be replaced except through stale tagging** (CheckService.java:34-36, 228-280). |
| 29 | s.97: stale checks taken back into the books; a substitute issued on presentation | **C / PCSO** | The stale period `checks.stale-after-days` is PCSO's (CheckService.java:45,245). It moves to the stale liability with approval (:262-279), and the stale monitor is in J/checkmanagement/internal/TreasuryReports.java:272-282. The substitute check is a new DV/check (not a dedicated flow). |
| 30 | s.98-99: reversion of unliquidated AP or unexpended balances | **N/A** | These are COA and national treasury actions on NG books. An AP ageing report would still help. |
| 31 | s.100: disbursing officers' monthly reports **by the 5th of the next month** | **P** | Cash Disbursement Record, Report of Cash Disbursed and Check Disbursement Record exist (docs/technical/reports.md:325-344, 518-537). **No deadline tracking.** |

### 2.5 Accountability and liability (ss. 101–108)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 32 | s.101(1), s.102: every officer with custody of funds or property is accountable | **C** | PAR/ICS names the employee holder (FA/AccountabilityService.java:25-33, M/V4_4:98-117). "My accountability" view (docs/phase1/increment-16.md). Cash: collector, cashier and petty cash custodian records. |
| 33 | s.101(2): accountable officers properly **bonded** | **G** | Bonds are tracked only for lottery agents (J/accountsreceivable/internal/AgentService.java; TOR 25.2.1). There is no record or expiry alert for the fidelity bonds of cashiers, collecting or disbursing officers, or property custodians. |
| 34 | s.103, s.82: personal liability for unlawful expenditures; suspensions or disallowances become final after 90 days | **G / PCSO** | No register of Notices of Suspension or Disallowance, persons liable, or settlement. This is in scope only if PCSO wants it (COA tracks it in its own systems). |
| 35 | s.104, s.105: head's supervision; officer liable for loss through negligence | **P** | Data exists for demand (custodian, carrying amount). There is no receivable-from-officer entry for property losses (C2022-004 rows 16-17). |
| 36 | s.106: written notice of illegality to a superior | **N/A** | Outside the system. Rejection reasons are recorded in the workflow. |
| 37 | s.107: render accounts at the times COA prescribes | **P** | Reports exist. There is no compliance calendar (see rows 26 and 31). |
| 38 | s.108: no pecuniary interest in agency contracts | **N/A** | Legal or HR declaration. A possible control is a supplier-vs-employee match, which is not built. |

### 2.6 Government accounting (ss. 109–119)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 39 | s.111, s.114: double entry GL; subsidiary records | **C** | JournalRules.java:79 (balanced). Subsidiary ledgers exist for AP, AR, PPE and inventory. |
| 40 | s.113, s.115: chart of accounts prescribed by COA; common terminology | **C / PCSO** | Chart master (J/accounting/internal/ChartService.java). The RCA sample is in docs/samples/coa-chart/chart-of-accounts-2019.csv. PCSO loads and approves it. |
| 41 | s.116: accounts in balanced fund groups | **C** | Per-fund balancing is enforced (JournalRules.java:85). |
| 42 | s.117: budgetary control accounts | **C** | Budget ledger with stages (J/budget/BudgetApi.java:21). It is a separate budget ledger rather than GL memorandum accounts, which is acceptable under current GAM practice. |
| 43 | s.118: unrealized estimated revenues are not booked | **C** | Revenue estimates live in the budget, not the GL. |
| 44 | s.119: expenditures and obligations of the year taken up in that year | **C** | Accrual AP on DV approval and IAR match; period close and year-end closing (J/accounting/internal/YearEndService.java:22). |

### 2.7 Reports and internal control (ss. 120–124)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 45 | s.121, s.122: financial reports, trial balances and physical inventory reports submitted to COA | **C** | Trial balance and statements (financialreporting). Physical count reports: RPCI (inventory CountService, J/inventory/internal/CountService.java:26-29), RPCPPE and RPCSP. |
| 46 | s.123, s.124: internal control (asset safeguarding, data accuracy) | **C** | Maker-checker workflows, SoD (SOD-03/04/10), approved configuration, and a hash-chained audit trail (J/audit/internal/AuditHashing.java:8-12) with a verifier. |

### 2.8 Audit access and records (ss. 28, 39, 43(4), 44, 95)

| # | Requirement | Status | Evidence / remark |
|---|---|---|---|
| 47 | s.39, s.43(1): COA may require the original documents behind any collection or payment | **C** | Read-only `AUDITOR` role (M/V1_3__identity.sql:101) with read access across modules (ap:dv:read, ap:rfp:read, cash, chk, fa, inv, proc, bud, acct, aud…). Payment-request attachments are viewable. |
| 48 | s.43(4), s.95: custody and preservation of paid vouchers, JEVs and check stubs; checks kept 3 years | **C / PCSO** | Records retention schedule of at least 10 years with legal holds; nothing is deleted (J/operations/internal/RetentionService.java:32). The period is configurable. |
| 49 | s.44: auditor checks property and supplies, including ocular verification | **C** | Physical counts with scanning and COA-witness lines on the RPCSP/RPCPPE templates. |

### 2.9 Sections with no system requirement (N/A)

These sections cover COA's organization, powers or procedures, or other parties:
- ss. 1–3, 5–27, 29–38, 40–42, 45–62;
- s.65 (NG General Fund);
- s.70 (Treasurer's acknowledgement);
- s.81–83 (auditor certificates and transcripts);
- s.84(3)-(4) (National Treasury warrants);
- s.87 (void contract liability);
- s.90 (rewards);
- s.120;
- s.125–131.

---

## 3. Counts

| Document | C | C/PCSO | P (incl. P/PCSO) | G (incl. G/PCSO) | N/A | Total |
|---|---|---|---|---|---|---|
| COA C2022-004 + annexes (32 rows) | 9 | 1 | 13 | 8 | 1 | 32 |
| PD 1445 (49 rows) | 17 | 7 | 14 | 4 | 7 | 49* |

\* The PD 1445 row count excludes the N/A group in §2.9.

COA C2022-004 detail:
- C: rows 2, 3, 20, 23, 24, 25, 28, 29, 31.
- C/PCSO: row 1.
- P: rows 5, 6, 11, 13, 15, 18, 19, 21, 22, 26, 27, 30, 32.
- G: rows 4, 7, 8, 9, 10, 12, 16, 17.
- N/A: row 14.

---

## 4. Prioritized gap list

**High:** legal or penal exposure, or audit findings likely in the first COA audit.
1. **s.89: no check for a prior unliquidated cash advance** before a new one (J/accountsreceivable/internal/EmployeeAdvanceService.java:183-218). Penal under s.128. Fix: refuse, or require an approved override, when the employee has an outstanding or overdue advance.
2. **C2022-004 §4.8–4.14: low-/high-valued semi-expendables are not modelled.** Missing pieces:
   - a configurable ₱5,000 split;
   - separate SPLV/SPHV ICS series;
   - accountability ending at the useful life for low-valued items (auto-cancel the ICS);
   - accountability only on return or relief for high-valued items;
   - 3-year ICS renewal alerts;
   - a check against re-issuing the same nature before expiry.
3. **Loss of property: relief from accountability and its entries are not built.** This covers:
   - PD 1445 s.73 and C2022-004 §4.18-4.19;
   - the 30-day relief clock;
   - Dr Due from Officers / Cr Other Deferred Credits, and the reversal on relief;
   - current replacement cost for issued items;
   - Loss of Assets triggered by the RLSDDSP rather than only by a disposal.

   Already logged as not built (CL-078(i), increment 16).
4. **s.4(6) complete documentation.** Add a PCSO-configurable required-documents checklist per claim or DV type that blocks approval, with attachments on the DV (only RFPs carry them now).
5. **Capitalization threshold not set** (`fa.capitalization-threshold`, CL-078(a)). PCSO must approve 50,000, effective retrospectively, and make the useful life mandatory for semi-expendable classes.

**Medium:**

6. **Semi-expendable impairment refused** (FA/ImpairmentService.java:82-83). §4.16 requires impairment of unissued items.
7. **Forms incomplete against the annexes:**
   - SPLC: missing UACS, impairment, adjusted cost and repair columns, plus fund filter (A.2).
   - SPC: missing fund cluster and transfers (A.1).
   - RegSPI: useful life printed blank, no re-issue or disposed columns, no running balance (A.4).
   - ITR: printed as a PTR, with fund cluster blank, transfer types hard-coded and no ICS no./date (A.5).
   - RLSDDSP: missing police notified, ICS reference, government ID and notarial block (A.9).
8. **No inter-agency property transfer or donation** (s.76, ITR "to another agency"). Only a disposal mode.
9. **s.86: no printed Certificate of Availability of Funds / ORS**, although funds are reserved at the PO.
10. **s.88: direct (non-PO) DVs** have no required certificate of delivery and acceptance, and nothing prevents an advance payment.
11. **s.92: SoD matrix.** Seed or let PCSO maintain conflicts between accounting or internal-audit roles and check signatories. There is no admin UI for `iam.sod_conflict`.
12. **s.101(2): no fidelity-bond register** for accountable officers (amount, expiry, alert).

**Low:**

13. **Deadline monitoring:**
    - collections not deposited by the next banking day (s.69(4));
    - disbursing-officer reports by the 5th (s.100);
    - RPCSP by 31 Jul and 31 Jan (A.8 F);
    - RLSDDSP within 30 days (A.9).

    The alert framework already exists (`notifications.AlertSource`).
14. **s.96: replacement of a lost released check**, with an indemnity bond.
15. **ss.77/80: clearance or final report of an outgoing accountable officer** (money and property).
16. **ss.82/103: register of COA suspensions and disallowances.** PCSO to decide on scope.
17. **Transitional reclassification** of pre-2022 items of ₱15k–<₱50k (§4.3–4.6). Handle at data conversion. PCSO to confirm its commercial or non-commercial classification for the equity account.
