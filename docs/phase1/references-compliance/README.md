# Compliance with the reference documents (docs/references)

Review of the FAS against the documents in `docs/references`, done on 20 November 2026. Every finding was checked in the
code or a migration; the detailed reports give file and line evidence for each one. The review only reads: nothing was
changed in the system.

## What the references are, and which apply to PCSO

| Document | What it is | Applies to PCSO? |
|---|---|---|
| GAM for NGAs 2016, Volume I | Accounting policies, procedures and illustrative entries | **Partly.** The TOR makes PFRS govern accounting and inventory, and GAM govern PPE and semi-expendable property (CL-010). NGA-only parts (NCA, MDS, LDDAP-ADA, ORS/RAPAL/RAOD, FAR 1–5) do not fit PCSO's corporate operating budget. |
| GAM 2016, Volume II | Books, registries, forms and reports (appendices 1–81) | **Partly**, same split. The property and inventory forms apply in full. |
| GAM 2016, Volume III (RCA 2015) | Chart of accounts for NGAs | **Structure only.** PCSO, as a GOCC, uses the Revised Chart of Accounts for Government Corporations (COA Circular 2020-002), already in `docs/samples/coa-chart`. Both use the same 8-digit structure and groups. |
| COA Circular 2022-004 and Annexes A and B | ₱50,000 capitalization threshold; semi-expendable property, its accounting, forms and procedures | **Yes** (covers government corporations). |
| PD 1445, Government Auditing Code | Fundamental principles on funds, property, disbursements, accountability and audit | **Yes.** |
| COA Financial Audit, Compliance Audit and DRRM audit manuals; Appendices A1–A20 | Written for COA auditors; checked for what the audited agency must provide | **Yes**, for audit support. DRRM is mostly not applicable (no DRRM or Quick Response Fund appropriation). |
| NGAS 2002 (NGA folders) | The old manual, revised by GAM 2016 | No: superseded. |
| LGU NGAS (LGU folders) | The manual for local government units | No: PCSO is not an LGU. |

## Results

| Document | Compliant | Partial | Gap | PCSO decision | Not applicable | Detail |
|---|---|---|---|---|---|---|
| GAM Volume I (policies) | 54 | 27 | 26 | 10 | 14 | [1-gam-volume-1-policies.md](1-gam-volume-1-policies.md) |
| GAM Volume II (forms, books) | 14 | 35 | 7 | 5 | 18 | [2-gam-volume-2-forms-and-books.md](2-gam-volume-2-forms-and-books.md) |
| Chart of accounts (RCA) | 20 | 8 | 5 | 1 | – | [3-chart-of-accounts.md](3-chart-of-accounts.md) |
| COA Circular 2022-004 | 10 | 13 | 8 | – | 1 | [4-coa-circular-2022-004-and-pd-1445.md](4-coa-circular-2022-004-and-pd-1445.md) |
| PD 1445 | 24 | 14 | 4 | – | 7 | same file |
| COA audit manuals | 21 | 16 | 5 | 2 | 4 | [5-coa-audit-manuals.md](5-coa-audit-manuals.md) |

"Compliant" includes rules where the reference leaves a value to the agency and PCSO sets it in the system (approval
limits, signatories, posting rules, templates). Many "Partial" rows in Volume II are forms the system prints but with
some prescribed boxes still blank although the data is held.

**Strong areas:**
- **General ledger:** balanced per fund, maker-checker, posted entries cannot be changed, adjustment periods and accrual
  reversal.
- **Subledgers:** they keep their control accounts.
- **Trial balances and statements:** pre- and post-closing trial balances, and comparative statements.
- **Cash:** bank reconciliation with a reviewer, and imprest petty cash.
- **Inventory:** perpetual, with stock and ledger cards.
- **Property:** the GAM property forms, depreciation, disposal and counts.
- **Budget:** controlled at PR, PO and DV.
- **Checks:** two signatures, and stale checks.
- **Audit support:** a hash-chained audit trail, a read-only COA auditor role, and record retention with legal holds.
- **Chart of accounts:** effective-dated, with approved posting rules and no account code hard-coded in the posting
  logic.

## Gaps, in priority order

Duplicates across the five reviews are merged. The references are the most direct ones.

### High: legal or audit exposure

All six were addressed in [increment 52](../increment-52.md); the settings they need (low-valued limit, claim types and their documents, bond requirement) are PCSO's to approve.

1. **A new cash advance is not refused while an earlier one is unliquidated.** PD 1445 s.89 and GAM Ch6 require this,
   and s.128 penalizes it. `EmployeeAdvanceService.requestAdvance` does not check. There is also no advance type with
   its liquidation deadline, and no fidelity-bond register for accountable officers.
2. **Low- and high-valued semi-expendable property** (C2022-004 §4.8–4.14) is not modelled:
   - the ₱5,000 split;
   - separate SPLV/SPHV ICS series;
   - automatic ICS cancellation of low-valued items at the end of their useful life;
   - the 3-year ICS renewal;
   - the re-issue check.

   The ₱50,000 threshold is configurable but not entered (CL-078). Useful life should be mandatory for semi-expendable
   classes.
3. **Lost property:** there is no relief-from-accountability flow (PD 1445 s.73, C2022-004 §4.18–4.19, GAM Ch10 §41).
   It needs:
   - the receivable from the officer at depreciated replacement cost;
   - the deferred credit;
   - the 30-day clock;
   - the reversal on relief.
4. **Prior-year audit recommendations (AAPSI)** are not tracked. Also missing: a register of COA notices of suspension,
   disallowance and charge, the disallowance receivable, and the COA submission-deadline calendar.
5. **Supporting documents:** journal vouchers, disbursement vouchers, supplier invoices, ORs and liquidations take no
   attachments. There is no required-documents checklist per disbursement type that blocks approval (PD 1445 s.4(6),
   CL-086 b).
6. **Dishonored checks:** a deposited receipt cannot be cancelled, and there is no Notice of Dishonored Checks or drawer
   receivable. There is also no cashier overage and shortage recording (GAM Ch5–6).

### Medium: accounting treatment

Items 7–11, 13–16, 18 and 19 were addressed in increments [53](../increment-53.md), [54](../increment-54.md),
[55](../increment-55.md) and [56](../increment-56.md). Items 12, 16, 17, 18 (budget data), 19 (PPE roll-forward) and
21–23 were addressed in increments [57](../increment-57.md) and [58](../increment-58.md). The printed COA forms are now
exact copies of COA's own: GAM Volume II's workbooks, and the scanned Annex forms of COA Circular 2022-004.

Still open, as they wait on PCSO or COA:
- **Item 10:** closing through the Revenue and Expense Summary account.
- **Item 17:** whether PCSO, as a GOCC, presents a budget-versus-actual statement.
- **Item 20:** whether the GAM cash journals are kept as books besides the PFRS/BIR books.
- **Item 16:** addressed in [increment 61](../increment-61.md): the SPLC, IIRUP and nine other property and supply forms now print from COA's own layouts. The UACS code, impairment and repair cells of the SPLC print blank until the data is held.

7. **PPE depreciation:**
   - the GAM 15th-of-month start rule cannot be set;
   - land cannot be non-depreciable (the class check needs a useful life above 0);
   - useful life and residual value cannot be revised as a change in estimate;
   - impairment cannot be reversed;
   - semi-expendable items cannot be impaired.
8. **PPE acquired other than by purchase:** the asset source is only IAR or OPENING. There is no path for donations,
   transfers in, or completed construction in progress, and no transfer out to another agency.
9. **Valuation:**
   - no allowance for impairment of receivables (PFRS 9 / GAM);
   - no inventory write-down to net realizable value (a stock adjustment must change quantity).
10. **Year-end:** unreplenished petty cash vouchers are not expensed, and unreleased checks are not restored to cash
    (GAM Ch19). Closing goes in one step to equity instead of through the Revenue and Expense Summary account (a PCSO
    decision).
11. **Petty cash:** no per-voucher ceiling, no anti-splitting check, and no list of excluded expense types.
12. **Not supported at all:** intangible assets, PFRS 16 / finance leases (the lease register only records rentals), an
    investments register, and restatement of prior-period errors.
13. **Chart of accounts:**
    - **Not stored:** normal balance and contra accounts. The side comes from the account type only, so accumulated
      depreciation and allowances can't be shown credit-normal, and abnormal balances aren't flagged.
    - **Not enforced:** the code structure (length, parent prefix, first digit matching the type).
    - **Not validated:** statement layouts, so an unknown account or an account on two lines is accepted.
    - **Import:** it only creates accounts.
    - **Funds:** they can be added only by migration (e.g. the Printing Cost Fund, CL-011).

### Medium: forms, books and reports

14. **Disbursement Voucher (App. 32):** these boxes print blank although the data is held: Mode of Payment, ORS/BURS
    No., MFO/PAP, and Box E (check or ADA no. and date, bank, JEV no., OR no.).
15. **Missing as documents:**
    - Report of Checks Issued (App. 35);
    - Report of Collections and Deposits (App. 26);
    - Report of Accountability for Accountable Forms (App. 67);
    - Liquidation Report;
    - Petty Cash Voucher and Report of Paid PCVs (App. 44, 48, 49).
16. **Missing fields:**
    - **RPCPPE:** accountable officer, designation, date of assumption; "type of PPE" prints the office.
    - **IIRUP:** fund cluster, officer, station.
    - **IAR:** RC code, PO and invoice dates, inspection date.
    - **SPLC:** UACS code, impairment and repair columns.
    - **RegSPI:** useful life, re-issue.
    - **ITR:** prints as a PTR.
    - **RLSDDSP:** police, ICS, ID and notarial fields.
17. **Financial statements:**
    - no Notes;
    - the statement of changes in equity has one column;
    - no budget-versus-actual statement (to confirm for a GOCC);
    - no export of statements.
18. **Data for COA's computer-assisted audit:**
    - The GL export lacks preparer, approver and timestamps.
    - There are no export sets for collections, checks, inventory movements, budget or the audit log.
    - Exports stop at 50,000 rows.
19. **Subsidiary ledger to GL reconciliations:** only inventory has one. Missing for payables, receivables, billing, the
    property register, cash advances and petty cash, and there is no PPE roll-forward per class.
20. **Cash Receipts, Cash Disbursements and Check Disbursements Journals** (App. 2–4) are not kept as books. PCSO and
    COA to say whether the PFRS/BIR books replace them.

### Low

21. **Due-date alerts:**
    - deposits by the next banking day (PD 1445 s.69);
    - disbursing officers' reports by the 5th (s.100);
    - semi-expendable count reports (31 July and 31 January);
    - loss reports within 30 days.
22. **Missing flows:**
    - replacing a lost or stale check;
    - clearing an outgoing accountable officer;
    - a periodic access review;
    - a customer confirmation letter;
    - tagging COA audit adjustments;
    - the schedule of taxes withheld due to BIR.
23. **Labelling and wording:**
    - The RPCSP sample is labelled "Appendix 68"; it is an Annex form of C2022-004.
    - The Volume II forms and summary number the appendices differently from no. 68 on (CL-096 a).
    - Dashed example codes appear in template previews and messages.

## Questions for PCSO and COA (new or narrowed)

- **Chart of accounts:** the GOCC chart (COA Circular 2020-002) applies, not the NGA RCA 2015 (narrows CL-010).
- **Books and registries:** does PCSO keep the GAM cash journals (CRJ, CDJ, CkDJ) and the budget registries, or do the
  PFRS/BIR books replace them?
- **Budget documents:** does PCSO issue a BURS, or its own obligation slip per commitment? Does it need MFO/PAP coding
  and the budget-versus-actual statement?
- **Year-end closing:** close through the Revenue and Expense Summary account, then to Retained Earnings?
- **Disasters:** must calamity assistance or donations be reported per disaster event (DRRM)?
- **Semi-expendable values:** the ₱50,000 capitalization threshold and the ₱5,000 low/high-value split, effective dates
  (CL-078).
