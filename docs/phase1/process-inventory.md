# Process inventory: from plan to payment and collection, reports, then configuration

Taken from the code on branch `fix/windows-versiondiff-casing` (commit c11aa07 plus the working tree) on 2026-12-16. It follows each process from start to finish: procurement (APP/PPMP → PR → canvass → PO → delivery), accounts payable (invoice → voucher → payment), and accounts receivable (sales → remittance → collection → write-off). For each step it gives the screen, the statuses, the approval, the budget effect, the GL entry, the number series and the settings the step reads. Reports and configuration follow.

The per-module inventory against the TOR is in [system-inventory.md](system-inventory.md). This document follows the processes across modules instead.

**Keys used in tables.** *Budget* stages are `PRE_COMMITMENT → COMMITMENT → ACTUAL → DISBURSED` (`budget/BudgetApi.java`). *GL* entries are written as posting-rule event/role (for example `IAR/SUSPENSE`). The accounts themselves come from approved posting rules. Paths are under `backend/src/main/java/ph/gov/pcso/fas/` unless shown otherwise.

## 0. Rules that apply to every process

| Area | How it works today | Consequence |
|---|---|---|
| Approvals | Every workflow is seeded with **one** step: a single independent approval until PCSO names its signatories. Up to five levels are possible through amount bands (`wf.workflow_step.min_amount`). A multi-level matrix for AP_DV, AP_RFP and CHK_SIGN is seeded as *proposed*, effective 2027-01-01 (`V9_2`). The engine refuses self-approval (SOD-01) and the same person on two levels (SOD-02); role conflicts are in `iam.sod_conflict` (SOD-04, SOD-06). | Five-level signatories (TOR 24.1.3, 24.2.2) wait on CL-016. |
| Numbering | `NumberingApi.allocate(series, {FUND, ORG_UNIT}, date)`. The format is the approved setting `numbering.<CODE>.format`. A number is allocated at the first submit and voided on rejection or cancellation; it is never reused. | **No series is seeded by migrations**; only the demo data creates them. A clean database cannot number PRs, POs, DVs and other documents until the series are set up. |
| GL posting | `PostingApi` and `AccountDetermination.account(event, role, fund, subtype, date)`. | **No posting rules are seeded** (`V2_5`: "none are seeded"). Posting fails with `NO_POSTING_RULE` until the rules are approved. Demo accounts are in `backend/src/test/java/localportal/DemoData.java`. |
| Budget control | Setting `budget.control-mode` per fund, `HARD` or `SOFT`. SOFT: an overrun needs a typed acknowledgement. HARD: refused unless an approved `BUDGET_OVERRIDE` exists. | Not seeded (CL-029). |
| Validation rules | PCSO's own checks (`DataValidation.enforce`) run on submit for PR, PO, IAR, RFP, DV, check, agent, remittance and cash advance. | — |
| Office scope | Every read and write is checked against the user's office and fund (Inc 162–166). | — |
| Uploads | Every file goes through `/imports`: only `.csv` or `.xlsx`, duplicate-file check by SHA-256, declared row count and control total, duplicate keys checked again at approval, maker-checker (`IMPORT_<TYPE>`), all-or-nothing commit, then a read-back reconciliation. | — |

---

## 1. Procurement: APP/PPMP → PR → canvass → PO → delivery

```
APP upload ─(comparison only)─┐
                              ▼
 PR (PRE_COMMITMENT) → CNAS (record) → canvass/award (or framework call-off)
   → PO (COMMITMENT) → IAR accepted (ACTUAL; Dr stock or expense / Cr IAR suspense)
   → property registration (non-stock) → supplier invoice & 3-way match → DV  (section 2)
```

### 1.1 APP and PPMP (budget planning)

| | |
|---|---|
| Screen | `/budget?tab=app` "APP vs actual" (`BudgetPlanning.tsx` `AppTab`). The plan itself is uploaded on `/imports` (type `APP_ITEMS`). Budget preparation is on `/budget?tab=preparation`. |
| Backend | `procurement/internal/AnnualProcurementPlan.java` (service, `AppItemImport`, `GET /api/v1/procurement/app/comparison`); budget proposals in `budget/internal/BudgetProposalService.java`. |
| Data | `procurement.app_item`: year, fund, office, item code, description, account, unit, quantity, estimated cost, mode, schedule. Unique by (year, fund, office, item). It has no status, version or revision. |
| Approval | `IMPORT_APP_ITEMS` with `bud:budget:approve`. Budget proposals use `BUDGET_PROPOSAL`; each approved line becomes a `bud.budget_line` with monthly phasing. |
| What it does | It compares approved, partly served and served POs of the year with the plan rows: `NOT_YET_PROCURED`, `WITHIN_PLAN`, `OVER_PLAN` or `NOT_IN_PLAN`. This is on screen only. |
| Budget / GL | None. |
| **Gaps** | **A PPMP is not modelled.** There is no APP/PPMP in the GPPB format, no "as of" report and no print (TOR 24.2.13, 24.3, waiting on CL-020). **The PR is never checked against the APP** (nothing outside the comparison reads `app_item`), although TOR 24.1.1 is marked Built on the strength of the budget check. A revised or supplemental APP cannot be loaded, because a re-upload is refused as a duplicate. The Javadoc cites CL-071 (dunning letters) instead of CL-020/CL-087(f). *An uncommitted worktree, `inc-180-app-ppmp`, is changing this area now.* |

### 1.2 Purchase request (PR)

| | |
|---|---|
| Screen | `/procurement?tab=requests`. Lines may charge different offices (bulk PR, TOR 24.1.7). Inventory's reorder list can also draft PRs (`PurchaseRequestApi.draft`). |
| Backend | `procurement/internal/PurchaseRequestService.java`, `ProcController.java`; tables `procurement.purchase_request`, `pr_line`. |
| Statuses | `DRAFT → PENDING → APPROVED → COMPLETED`; also `REJECTED` (number voided), returned to `DRAFT` (keeps its number), and `CANCELLED`. The approver may cancel the unordered remainder of an APPROVED PR. |
| Approval | `PROC_PR` (`proc:pr:approve`). SoD: REQUISITIONER vs PROCUREMENT_APPROVER (SOD-06). |
| Budget | Checked on submit. On approval each line moves to **PRE_COMMITMENT** at its estimate; a cancelled remainder releases it. |
| GL | None. |
| Number | `PURCHASE_REQUEST` {FUND, ORG_UNIT}. |
| Settings | `proc.pr-categories` (once approved, every PR must use one), `budget.control-mode`. |
| Checks | Active fund and office; postable, non-control account; item active in the item master, with its unit; quantity > 0; cost > 0; required-by date not past; purpose. |
| Outputs | PR register by category and status (Reports tab, TOR 24.1.4/24.1.5); attachments (TOR 24.1.6). |
| **Gaps** | **No printable PR form** (GAM Appendix 60). |

### 1.3 CNAS (PS-DBM certificate of non-availability of stock)

`/procurement?tab=cnas`, `procurement/internal/CnasService.java`. A record only: no status, workflow, budget effect or GL. The PR must be approved; quantities cannot exceed the PR's. Prints `CNAS`. **It gates nothing:** a common-use item can be canvassed without a CNAS.

### 1.4 Canvass and award

| | |
|---|---|
| Screen | `/procurement?tab=canvass`. Reports tab: top-10 lowest prices. |
| Backend | `procurement/internal/CanvassService.java`; table `procurement.quotation`; award fields on `pr_line`. |
| Rules | Works on APPROVED PRs only. The supplier must be able to transact and must not be a claimant. Awarding anything but the lowest price needs a reason (audited MEDIUM). The award is fixed once the line is on a PO. |
| Approval / budget / GL / number | None. Permission `proc:canvass:manage`; SoD PROCUREMENT_OFFICER vs PROCUREMENT_APPROVER. |
| **Gaps** | **No printable Abstract of Quotations / Summary of Canvass.** Ranking is by price only (CL-074c). |

### 1.5 Framework agreements and call-offs

| | |
|---|---|
| Screen | `/procurement?tab=frameworks` (`FrameworkAgreements.tsx`). |
| Backend | `procurement/internal/FrameworkService.java`, `FrameworkController.java`; tables `framework_agreement`, `framework_item`, `framework_call_off`. |
| Statuses | `DRAFT → PENDING → ACTIVE → TERMINATED`; also `REJECTED`. The database enforces decided-by ≠ prepared-by. |
| Approval | `PROC_FRAMEWORK` (`proc:po:approve`). |
| Call-off | Awards the PR line's whole remainder to the agreement's supplier at the agreed price. Refused outside the period, or above the item maximum or the ceiling. The PO then comes from "Generate". |
| **Gaps** | **Call-offs are never reversed:** a cancelled PO or a re-award still uses up the ceiling. The same PR line can be called off twice. Agreements carry no fund or office. |

### 1.6 Purchase order (PO)

| | |
|---|---|
| Screen | `/procurement?tab=orders`: "Generate from approved PRs", submit, discard, request cancellation, attachments. |
| Backend | `procurement/internal/PurchaseOrderService.java`; tables `purchase_order`, `po_line`. |
| Generation | One draft per supplier and fund from awarded, unordered quantities. Lines from several PRs of the same fund may be combined (TOR 24.2.14); a different fund is refused. |
| Statuses | `DRAFT → PENDING → APPROVED → PARTIALLY_SERVED → SERVED`; `REJECTED`; `APPROVED → CANCEL_PENDING → CANCELLED` (only when nothing has been delivered); `DRAFT → CANCELLED` (discard). A purchase return moves SERVED back to PARTIALLY_SERVED or APPROVED. |
| Approval | `PROC_PO` and `PROC_PO_CANCEL` (`proc:po:approve`). |
| Budget | On approval the PR's PRE_COMMITMENT is released and **COMMITMENT** is charged to the PR line's budget line. Cancellation releases it. |
| GL | None. |
| Number | `PURCHASE_ORDER` {FUND, ORG_UNIT}. |
| Outputs | `PO_SUMMARY` "Summary of Purchase Orders"; PO monitoring with days late (TOR 24.2.6, 24.2.12). |
| **Gaps** | **No printable PO form** (GAM Appendix 61). **A partly served PO cannot be closed short**, so its undelivered commitment stays (CL-077f). The endpoints for manual line consolidation (`POST /orders`) and PO terms (`PUT /orders/{id}/terms`) have no screen. There is no separate obligation (ORS/BURS) stage; COMMITMENT stands in for it. |

### 1.7 Delivery, inspection and acceptance (IAR)

| | |
|---|---|
| Screen | `/inventory?tab=receiving`; Print IAR; `IAR_MONITORING` in Reports. |
| Backend | `inventory/internal/ReceivingService.java`, `InvController.java`. |
| Statuses | `DRAFT → PENDING → ACCEPTED`; also `REJECTED` and `CANCELLED`. |
| Approval | `INV_IAR` (`inv:iar:accept`). Inspection and acceptance are one step. SoD: SUPPLY_OFFICER vs INSPECTION_OFFICER. |
| Checks | PO approved or partly served; one delivery receipt is received only once per PO; delivery date between the PO date and today; accepted ≤ delivered ≤ what is left on the PO. |
| On acceptance | Stock enters the stock ledger at the PO price. Budget moves **COMMITMENT → ACTUAL**. GL: Dr `INVENTORY/STOCK` (or the PR line's account for non-stock) / Cr `IAR/SUSPENSE`. The PO lines are marked delivered. |
| Number | `IAR` {FUND, ORG_UNIT of the warehouse}. |
| Returns | `INV_RETURN`, series `PURCHASE_RETURN`. Only goods not yet invoiced can be returned; the GL, budget and PO entries are reversed. **A debit memo for invoiced goods is not built** (CL-077e). |

### 1.8 Property registration from the IAR

`/property?tab=register`, `fixedassets/internal/RegisterService.java`. Accepted non-stock IAR lines are registered one asset per unit (series `PROPERTY_NUMBER`); PAR and ICS are issued later. The asset class's account must equal the account charged. No GL entry (the IAR already posted it) and no budget effect. **The step is manual and nothing forces it.**

---

## 2. Accounts payable: request → invoice → voucher → payment

```
Payment request (RFP) ─┐
Matched supplier invoice ─┼→ Disbursement voucher (taxes withheld; budget ACTUAL; Dr expense / Cr withholding, payable)
Petty cash, cash advance, feeds, DST/LGU ─┘
   → check (prepare → sign → release) | cash | payment outside FAS (ADA)  → DISBURSED
   → AP ledger, aging, posting proof, BIR 2307 and returns, supplier confirmations
```

### 2.1 Payment request (RFP)

| | |
|---|---|
| Screen | `/payment-requests` (`PaymentRequestsPage.tsx`). |
| Backend | `accountspayable/internal/PaymentRequestService.java`, `PaymentRequestController.java`; supporting-document checklist `RequestDocuments.java`. |
| Statuses | `DRAFT → PENDING_APPROVAL → APPROVED → VOUCHERED`; `REJECTED`; `CANCELLED`. A withdrawn DV returns it to `APPROVED`. |
| Approval | `AP_RFP` (`ap:rfp:approve`, department manager). |
| Checks | The supplier can transact; any PO belongs to the same supplier; non-control accounts; billings total equals charges total; on submit at least one billing and a complete document checklist for the claim type. |
| Number | `PAYMENT_REQUEST` {FUND, ORG_UNIT}. |
| Budget / GL | None. "Prepare voucher" creates a draft DV. |

### 2.2 Supplier invoice and three-way match

| | |
|---|---|
| Screen | `/payables`, tabs Supplier invoices, Match exceptions, Billing age. |
| Backend | `accountspayable/internal/InvoiceMatchService.java`, `MatchRules.java`; tables `ap.supplier_invoice`, `ap.match_exception`. |
| Statuses | `DRAFT → PENDING_APPROVAL → APPROVED → VOUCHERED → PAID`; `REJECTED`; `CANCELLED`. Match result `MATCHED` or `EXCEPTION`; only MATCHED can be submitted. |
| Match | Each line is matched to the PO price and to accepted, not-yet-invoiced IAR lines, oldest first. Exception codes: QTY_NOT_RECEIVED, PRICE_VARIANCE, TOTAL_MISMATCH, DISCOUNT_TOO_LARGE, SUPPLIER_NOT_ACTIVE. Duplicate invoice numbers per supplier are refused. Submissions are locked per PO. |
| Approval | `AP_MATCH` (`ap:match:approve`); SoD AP_CLERK vs AP_DEPARTMENT_MANAGER. |
| GL | Dr `IAR/SUSPENSE` ± `AP_MATCH/PRICE_VARIANCE`, Cr `AP_MATCH/DISCOUNT`, Cr `AP_MATCH/CLEARING` (supplier subledger). |
| Budget | A price variance adjusts ACTUAL; a discount releases it. |
| Late delivery | `DeliveryPenaltyService` (`AP_PENALTY`, setting `ap.late-delivery-penalty`, RA 12009 IRR default); withheld on the DV through `AP_VOUCHER/PENALTY`. |
| Settings | `ap.match-tolerances`. **Not set**, so prices must equal the PO's exactly (CL-018). |

### 2.3 Disbursement voucher (DV)

| | |
|---|---|
| Screen | `/payables?tab=vouchers`: Print DV, Print DV with check, BIR 2307 for the voucher, funding details. |
| Backend | `accountspayable/internal/VoucherService.java` (`DisbursementApi`). |
| Created from | A manual draft; an RFP; a matched invoice (auto-submitted); petty cash replenishment; a cash advance; PCSO feed postings; DST and LGU share computations. |
| Statuses | `DRAFT → PENDING_APPROVAL → APPROVED → PAID`; `REJECTED`; `CANCELLED`; `APPROVED → CANCEL_PENDING → CANCELLED` (`AP_DV_CANCEL`, refused while a payment is in progress). A voided payment moves PAID back to APPROVED. |
| Approval | `AP_DV` (`ap:dv:approve`, Chief Accountant or Controller). Documents are checked again at approval. |
| Taxes | `ap.withholding-taxes` by supplier tax category and VAT status, or the built-in table (`TaxDefaults.java`) until PCSO approves one. Approved exemptions (`TaxExemptionService`) remove the taxes they cover. |
| Budget | Checked on submit. Charged to **ACTUAL** at approval. Lines already charged at receipt and accounts in `ap.budget-exempt-accounts` are skipped. |
| GL | Dr each charge line (AP clearing for invoice lines) / Cr `AP_VOUCHER/WITHHOLDING` per tax code / Cr `AP_VOUCHER/PENALTY` / Cr the payable (the supplier's reconciliation account or `AP_VOUCHER/PAYABLE`). Foreign-currency lines keep the foreign amount and rate. |
| Number | `DISBURSEMENT_VOUCHER` {FUND, ORG_UNIT, FUNDPREFIX from `ap.dv-fund-prefixes`}. |
| Settings | `ap.withholding-taxes`, `ap.claim-types` (COA Circular 2012-001 list built in), `ap.budget-exempt-accounts`, `ap.dv-fund-prefixes`, `budget.control-mode`. |
| **Gaps** | **No ORS/BURS document and no obligation stage for a DV without a PO:** its budget goes straight to ACTUAL. The ORS/BURS number is free text in `ap.dv_funding`. |

### 2.4 Payment

| Way | Screen and backend | Statuses and approval | GL and budget |
|---|---|---|---|
| **Check** | `/checks` (to prepare, checks, booklets, reports, life cycle) and `/check-preparation` (batches, manual checks, printing, positive pay, bank interfaces, assignment rules, funds available). `checkmanagement/internal/CheckService.java`, `CheckBatches`, `CheckPrinting`, `ManualChecks`, `PositivePay`. | `PREPARED → PARTLY_SIGNED → AVAILABLE → RELEASED`; `CANCEL_PENDING → CANCELLED` (`CHK_CANCEL`); `STALE_PENDING → STALE` (`CHK_STALE`). Signing is `CHK_SIGN` (sign1, then sign2); the preparer cannot sign. Also CHK_MANUAL, CHK_REPRINT, CHK_FORM_VOID, CHK_RELEASED_VOID. | On preparation: Dr payable / Cr bank. Insufficient book balance is a hard stop. On release the DV becomes PAID and the budget moves **ACTUAL → DISBURSED**. A stale check posts to `CHECK/STALE`. |
| **Cash** | `/checks`, "Pay in cash"; `cashmanagement/internal/CashPaymentService.java`. | Peso vouchers only; insufficient cash is refused. | Dr payable / Cr `CASH_DISBURSEMENT/CASH`, then released. |
| **ADA / auto-debit** | Life cycle tab "Paid outside FAS"; `OutsidePayments.java`. | `CHK_OUTSIDE_PAY`, approved by the treasurer. | Dr payable / Cr bank (source `BANK_PAYMENT`). |

Settings read: `checks.reservation-minutes`, `checks.duplicate-window-days`, `checks.stale-after-months` / `-days`, `checks.micr-brstn`, `checks.preparation-sla-hours` / `-basis`, `checks.returned-uncashed-handling`, `checks.outside-payment-link-days`, `checks.cash-requirement.*`, `checks.fund-sources.cash-accounts`.

**Gaps:** **no LDDAP-ADA is generated**; ADA is only recorded after the fact. Payments outside FAS (`BANK_PAYMENT`) appear to be **missing from the AP ledger filter and the daily posting proof** (`ApLedgerReports.java:60`, `DailyPostingProof.java:180-187`).

### 2.5 After payment

| Step | Screen | Notes |
|---|---|---|
| Payment register, billings tracking, transmittal slips | `/payment-processing` | Transmittal slip series TS-yyyy-nnnnn; prints `TRANSMITTAL_SLIP`. |
| Tax compliance | `/payables?tab=bir2307`, `/tax-compliance` | BIR 2307/2306 per payee per quarter; 0619-E/F, 1600, 1601-EQ/FQ, 1604-E, alphalist; DST (Form 2000, `ap.dst`); LGU shares (`ap.lgu-shares`). **No voucher is generated to remit withheld taxes; there are reports only.** Which date governs the 2307 is open (CL-084). |
| AP ledger and posting proof | `/ap-ledger` | Daily proof at 00:30; the reviewer must differ from the person who ran it (`ap.daily-posting-review-days`). Prints `GL_POSTINGS_SUMMARY`. |
| Aging and supplier ledger | `/payables` tabs Aging, Supplier ledger, By fund | Buckets 30/60/90 by default. |
| Supplier confirmations | `/supplier-confirmations` | Series `AP_CONFIRMATION`; second request at 07:00 after `ap.confirmation-second-request-days`; public reply page. |
| Prepaid and accrued | `/expense-schedules` | `AP_SCHEDULE`; posts every 6 hours once a month has ended. |
| Supplier master | `/suppliers` | `SUPPLIER_CHANGE` maker-checker. Statuses ACTIVE, ON_HOLD (can transact but not be paid), BLOCKED, INACTIVE. Setting `sup.account-groups`. |

---

## 3. Accounts receivable: sales → remittance → transfer → collection → write-off

```
Agent master upload ─┐
Sales upload (drawn / advance) → split by rev.allocation-rules → receivable OPEN per fund
   (Dr SALES/RECEIVABLE / Cr SALES/REVENUE or SALES/ADVANCE)
Bank remittance upload (ONCOLL, e-pay) → applied: EXACT / SHORT / EXCESS → receivable PAID
   (Dr REMITTANCE/UNTRANSFERRED / Cr SALES/RECEIVABLE)
   → transfer to each fund's bank (Treasurer)
Overdue → penalties and fees → dunning / demand letters → collection case → write-off (policy, COA band) → recovery
Employee cash advances (via DV) → liquidation;   Customer billing (separate subledger)
```

### 3.1 Agent master file

`/receivables?tab=agents` and `tab=masterfile`; `accountsreceivable/internal/AgentService.java`. Upload type `AGENT_MASTER` (`IMPORT_AGENT_MASTER`, `ar:agent:approve`), keyed by agency code with before and after values. Statuses ACTIVE and INACTIVE. The agency code is fixed and unique. The branch must exist. Access is scoped to the branch. No GL. **The file layout is our proposal (CL-069).** *An uncommitted worktree, `inc-181-ar-uploads`, is changing this area.*

### 3.2 Sales upload and revenue allocation

| | |
|---|---|
| Upload | `SALES` (`revenueallocation/internal/SalesImport.java`), `IMPORT_SALES` (`rev:sales:approve`). Columns: business date, draw date, game, agency, gross, deductions, net due. Duplicate key agency/game/business date/draw date. Also fed by the LOTTERY system feed (`/integrations`, simulator until PCSO gives endpoints). |
| Split | `rev.allocation-rules` per game. The rates must add up to 1, and the rounding difference goes to the largest share. Placeholder: 55% prize, 30% charity, 12% operating, 3% printing cost (RA 1169). |
| Effect | One `ar.receivable` per fund and category, status OPEN. |
| GL | Dr `SALES/RECEIVABLE` (agent subledger) + `SALES/DEDUCTION` / Cr `SALES/REVENUE`, or `SALES/ADVANCE` when the draw is later than the sale. One journal per sales date. |
| Advance sales | `/revenue?tab=advance`: Dr `SALES/ADVANCE` / Cr `SALES/REVENUE`, one journal per draw date. **Recognised every evening by `AdvanceRecognitionJob`** (property `fas.revenue.advance-recognition-cron`, placeholder 22:30 Manila, after PCSO's last regular draw at 9 PM) for every draw up to the day, so a missed evening is caught up; it takes only lines not yet recognised, under a row lock, so a second run posts nothing. Recognition by hand stays available. |
| Reallocation | `REV_REALLOCATION`; refused once anything has been collected or written off. |
| Other settings | `rev.fund-distribution`, `rev.forfeiture-treatment`, `rev.prize-claim-days`, `rev.recognition-points`. |

### 3.3 Remittances and reconciliation

| | |
|---|---|
| Upload | `REMITTANCE` (`IMPORT_REMITTANCE`, `ar:remittance:approve`). Columns: bank account, date, bank reference, agency, branch, payment mode (ONCOLL, EPAY), amount, sales date to. Duplicate key: bank account and reference. |
| Applying | Amount due = the agent's OPEN receivables up to the sales date. Exact: everything is cleared. Short or excess: the rule in `ar.remittance-allocation` (PRO_RATA, OLDEST_FIRST or FUND_PRIORITY; excess becomes AGENT_CREDIT). **With no rule approved, the remittance waits as `PENDING_RULE`.** |
| Statuses | `UNMATCHED`, `PENDING_RULE`, `HELD`, `APPLIED`; outcome `EXACT`, `SHORT` or `EXCESS`. Exceptions are assigned to an agency, retried or held, each with a note. |
| GL | Dr `REMITTANCE/UNTRANSFERRED` / Cr `SALES/RECEIVABLE`; any excess goes to Cr `REMITTANCE/AGENT_CREDIT`. |
| Screens | `/receivables` tabs Remittances (daily monitoring, TOR 25.1.13), Exceptions, AR balance, Aging (buckets you choose), agent subsidiary ledger. |
| Agent credits (CL-068c) | An excess kept as credit (`excessKind` CREDIT) is **applied every evening to the agent's open dues** up to the day, oldest due and oldest credit first (`AgentCredits`, job `fas.ar.agent-credit-cron`, placeholder 23:00, before the night's penalty run). No approval: it is legal compensation of two due debts (Civil Code arts. 1278–1279, 1290). One journal per agent and run, source `AGENT_CREDIT`: Dr `REMITTANCE/AGENT_CREDIT` / Cr `SALES/RECEIVABLE` (both on the agent's subledger), and Dr / Cr `REMITTANCE/UNTRANSFERRED` between funds when the due is in another fund than the credit, so every fund balances and the funds' transfer positions follow. Kept in `ar.agent_credit_application`; the agent ledger shows each application (`AGENT_CREDIT`) and the credit still held. A REFUND excess is never applied. |
| **Gaps** | There is no remittance system feed. **Float / Not-on-Us (TOR 25.1.10) is not built here;** it is in the uncommitted worktree `inc-183-float-not-on-us`. Short and excess changes are in `inc-182-short-excess`. |

### 3.4 Transfer to fund accounts

`/receivables?tab=transfers`, `AllocatedTransferService.java`. Workflow `AR_REMITTANCE_TRANSFER` (Treasurer). Statuses `PENDING → POSTED | REJECTED | WITHDRAWN`. A transfer cannot exceed the fund's allocated position (TOR 25.1.7), and cash-management transfer limits apply. GL: Dr the fund's bank / Cr `REMITTANCE/UNTRANSFERRED`.

### 3.5 Cashier collections (official receipts)

`/cash` (order of payment → receipt → deposit). Series `ORDER_OF_PAYMENT`, `CASH_RECEIPT` (or per cashier through `cash.receipt-numbering`), `DEPOSIT_SLIP`. GL: Dr `COLLECTION/UNDEPOSITED` / Cr `COLLECTION/REVENUE`. **Receipts do not settle agent receivables or billing bills;** agent AR is cleared only by bank remittance uploads.

### 3.6 Penalties and fees

`/receivables?tab=penalties`. Overdue penalties are assessed once per open sales receivable and rule after the grace days: Dr `SALES/RECEIVABLE` / Cr `AR_PENALTY/INCOME`. **A daily job assesses them** (`ArJobs`, property `fas.ar.penalty-cron`, placeholder 00:30 Manila); assessing by hand stays available. **No approval per assessment** (decided 2026-12-16): the charge follows by arithmetic from the approved `ar.penalty-rules`, which is itself made and approved under maker-checker; what needs judgement, a manual fee, keeps its approval. A unique index on the penalty's source makes a charge impossible to repeat even when the job and a user assess at once. Manual fees go through `AR_FEE` (supervisor): Dr `SALES/RECEIVABLE` / Cr `AR_FEE/INCOME`. Setting `ar.penalty-rules`; with none approved the step is refused with `NO_PENALTY_RULES`.

### 3.7 Dunning and demand letters, collection cases

- **Letters** (`/receivables?tab=letters`, `LetterService.java`): batches for agents or employees by days overdue (dunning) or by criteria (demand). **Dunning batches are also drafted every Monday by a job** (`ArJobs`, property `fas.ar.dunning-cron`, placeholder 06:00 Monday, so they are reviewed before the work week), as no user (criteria "Drafted by the weekly dunning job"); a debtor gets each template's letter once for the same oldest debt. Release is still `AR_LETTER_RELEASE`, submitted by a person; batch statuses `DRAFT → PENDING_RELEASE → RELEASED | REJECTED`. Each letter is numbered from `AR_LETTER` on release. Setting `ar.letter-templates`. **Printing is the browser's print only; there is no document template.**
- **Collection cases** (`/receivables?tab=cases`): one open case per debtor, `OPEN → LEGAL → CLOSED`. Actions: call, visit, letter, payment arrangement, wage or bank garnishment, legal endorsement. Garnishment and legal actions need `ar:collection:legal`. Record only; no GL.

### 3.8 Write-off, allowance and recovery

| Path | Workflow and statuses | GL | Setting |
|---|---|---|---|
| Residual write-off (small differences, TOR 25.1.20) | `AR_WRITE_OFF` (supervisor); `PENDING → POSTED`. The whole open balance must be within the threshold. | Dr `AR_WRITE_OFF/EXPENSE` / Cr `SALES/RECEIVABLE` | The policy's `residualLimit`, else `ar.writeoff-threshold` (**no form, no placeholder**) |
| Write-off request (COA Circular 2016-005) | `AR_WRITE_OFF_REQUEST`: AR supervisor → Chief Accountant → Legal and GM above ₱100,000. `DRAFT → PENDING → AWAITING_COA → POSTED / COA_DENIED`. Checked against the policy for age, dormancy, grounds, accounts and documents. | Dr `AR_WRITE_OFF/ALLOWANCE` (or EXPENSE when the method is DIRECT) / Cr the receivable | `ar.writeoff-policy` (placeholder: 10 years, COA bands ₱100k / ₱1M) |
| Recovery (COA Circular 2022-001) | `AR_WRITE_OFF_RECOVERY` | Restores the receivable, then records the collection | — |
| Allowance for impairment (PFRS 9 provision matrix) | `AR_ALLOWANCE` (Chief Accountant) | Dr `AR_ALLOWANCE/IMPAIRMENT_LOSS` / Cr `AR_ALLOWANCE/ALLOWANCE` (reversed for a decrease) | `ar.impairment-rates` |

Screens: `/receivables` tabs Residual write-offs, Write-off requests, Write-off policy, Allowance for impairment. Prints `AR_WRITE_OFF_REQUEST` and `AR_WRITTEN_OFF_ACCOUNTS`.

**Loose ends:**

- Write-off request numbers (`WOR-YYYY-NNNN`) are made in code, not from a number series.
- Customer write-offs do not close the bills in billing.
- The allowance written down by a write-off (`AR_WRITE_OFF/ALLOWANCE` per debtor type) and the allowance built by the provision matrix (`AR_ALLOWANCE/ALLOWANCE` per fund) are separate rule keys.
- The `AR_ALLOWANCE` roles are missing from the posting-rules screen's catalogue.

### 3.9 Employee receivables (cash advances)

`/employee-receivables`, `EmployeeAdvanceService.java`.

- **Advance:** series `CASH_ADVANCE`; paid through a DV charged to `CASH_ADVANCE/RECEIVABLE`. Statuses `UNPAID → OUTSTANDING` (when the DV is paid) `→ LIQUIDATED`; `CANCELLED` if the DV is withdrawn. A new advance is refused while an earlier one is unsettled. Fidelity bond cover is required when `ar.advance-bond-required` is true (**no form**).
- **Liquidation:** `AR_LIQUIDATION`. GL: Dr expenses + `CASH_ADVANCE/REFUND` / Cr the advance. The budget moves to ACTUAL and then DISBURSED.
- **Prints:** `LIQUIDATION_REPORT`, `EMPLOYEE_ADVANCE_STATEMENT`, `OFFICER_CLEARANCE`.

### 3.10 Customer billing (separate receivable)

`/billing`.

- **Bills:** `DRAFT → FINALIZED → SENT → PARTIALLY_PAID → PAID`; `CANCEL_PENDING → CANCELLED`. Series `E_BILL`, `E_INVOICE`, `E_RECEIPT`, `BILL_CREDIT_NOTE`, `BILL_DEBIT_NOTE`.
- **GL:** Dr `BILLING/RECEIVABLE` / Cr `BILLING/REVENUE` + `BILLING/OUTPUT_TAX`. A payment posts Dr `BILLING/CASH` / Cr `BILLING/RECEIVABLE`.
- **Jobs:** recurring bills, overdue notices, monthly statements, BIR EIS sending, e-delivery, gateway reconciliation.
- **Gaps:** **not connected to agent AR**, and `BillingApi` has no caller outside billing. BIR EIS and the payment gateway are simulators until accreditation and a provider exist.

---

## 3A. From AP and AR to the journal, the ledgers and the statements

Every GL entry in sections 1–3 goes through one posting engine. A module never writes to the ledger itself.

```
AP / AR / cash / checks / revenue / billing document approved
  → PostingApi.post(PostingRequest)                       accounting/internal/PostingService.java
      validate: accounts exist on the date, office exists, debits = credits, segment rules,
                PCSO's journal validation rules, adjustment-period restriction
      lock the period (closed month → first open month if accounting.closed-period-posting allows)
      number it from the JEV series (fund / type / book per CL-057)      ← series not seeded
      journal saved as type SYSTEM, status POSTED, with preparer and approver of the source document
      acct.gl_balance updated (the only writer)                          ← per account, fund, office, period
      acct.posting_link: source type + reference + event → journal       ← one journal per event, idempotent
  → Journals screen (/journals, filter "Source module"): opens the journal and its source documents
  → Ledgers (/ledgers): trial balance, general ledger, general journal, books of original entry
  → Subsidiary ledgers vs GL (/ledgers and /reports/subledger-reconciliation)
  → Financial statements (/statements, COA statements, PFRS) read LedgerApi.balances (gl_balance)
      and drill back down: statement line → account → journal → source document
```

| Check | Where | What it proves |
|---|---|---|
| Journals balance | `AccountingChecks` integrity check | Each posted journal's lines balance and equal its totals |
| Ledger equals entries | `ACCT_GL_BALANCE` integrity check | `gl_balance` equals the sum of posted journal lines per account, fund, office and period |
| Documents are posted | `PostedSources` in AP, AR, cash, checks, revenue, billing, inventory, property and reporting | Every document whose status says it posted has a posted journal |
| Refused postings | `/ledgers` tab Posting exceptions (`PostingExceptions`) | A posting refused for a missing rule, account or closed period is logged, even though the document rolls back |
| AP ledger vs GL | `/ap-ledger` Daily posting proof | Payables postings of the day agree with the GL and are reviewed by another person |

**Subsidiary ledgers reconciled with the GL:** `SUPPLIER_PAYABLES` (approved vouchers not yet paid), `AGENT_RECEIVABLES`, `CASH_ADVANCES`, `BILLING_RECEIVABLES`, `UNDEPOSITED_COLLECTIONS`, `INVESTMENTS`, petty cash, stock, property, lease liability, cash in bank, inter-branch, and control-account tags.

**System journals cannot be reversed on the Journals screen.** The source document is cancelled instead (for example `AP_DV_CANCEL`), and the cancellation posts the reversal.

**Gaps on this path:**

1. **The `JEV` number series is not seeded.** Together with the posting rules (5.1), this means that on a clean database **every AP and AR approval is refused at posting**. The document rolls back and the refusal goes to Posting exceptions.
2. **Some clearing accounts have no subsidiary ledger to reconcile against.** `IAR/SUSPENSE` (goods received, not invoiced), `AP_MATCH/CLEARING` and `REMITTANCE/UNTRANSFERRED` (collections awaiting transfer) are posted but not reconciled. An item stuck in them shows only as a ledger balance.
3. **Both sides are now tested end to end:** `PurchaseOrderToLedgerIT` covers purchases and `SalesToLedgerIT` covers agents' sales, both below.
4. **Fixed 2026-12-16: postings that were silently dropped.** The engine keeps one journal per source type, reference and event. Five callers reused a reference, so a later posting was answered with the earlier journal and never reached the GL, while the agents' receivables did record it:
   - a sales file with several days posted only the first day;
   - a second advance-sales recognition for the same draw date was dropped;
   - a second penalty assessment on the same day was dropped;
   - a second prize forfeiture booking on the same day was dropped;
   - a second allowance for the same fund and date was dropped.

   Each now has a reference of its own: sales by job and date, advance sales by draw and first sale, penalties by run, forfeitures by date and first prize, the allowance by fund, date and run. `SalesToLedgerIT` found the first three. **Still open:** the engine itself returns the earlier journal without complaint whenever a reference repeats with a *different* idempotency key. Refusing that case instead would catch any further collision. It needs a full regression run first.

### Test: 20 purchases from the PO to the books (`PurchaseOrderToLedgerIT`)

`backend/src/test/java/ph/gov/pcso/fas/accountspayable/internal/PurchaseOrderToLedgerIT.java`, run on SQL Server. All 20 runs passed on 2026-12-16.

Each run uses its own office, accounts, supplier, bank account and budget, and goes through these steps:

1. PR, award and PO approved.
2. Delivery inspected and accepted.
3. Invoice matched and approved.
4. Any late-delivery penalty approved.
5. Voucher approved.
6. Payment: either a check (prepared, signed twice, released) or cash.

At each step it checks the budget stage, the GL balances and the PO status. It then checks the following:

- **Journals:** exactly one posted, numbered, balanced system journal per step: IAR accepted (one per delivery), invoice matched, voucher approved, check prepared or cash paid. Each is linked to its source document, and there are no manual journals.
- **Ledger:** the ledger balance of every account equals the sum of its journal lines.
- **Trial balance:** the figures the statements read (`LedgerApi.balances`) balance for the office. Stock, expense, price variance, discount, withholding tax, penalty and cash or bank hold the expected amounts. Goods-received suspense, AP clearing and the supplier payable end at zero.
- **Subledger:** the payables subsidiary ledger equals the GL while the voucher is unpaid, and both are zero after payment.
- **Budget:** commitment, then actual, then disbursed. A rejected remainder stays committed.

| # | Scenario | Pay |
|---|---|---|
| 1 | Stock, one delivery | Check |
| 2 | Stock, one delivery | Cash |
| 3 | Service only | Check |
| 4 | Service only, no withholding | Cash |
| 5 | Stock and service | Check |
| 6 | Two deliveries | Check |
| 7 | Two deliveries of two items | Cash |
| 8 | Invoice price above the PO, within tolerance | Check |
| 9 | Invoice price below the PO | Check |
| 10 | Purchase discount | Check |
| 11 | Purchase discount, no withholding | Cash |
| 12 | Delivered 10 days late, penalty withheld | Check |
| 13 | Service 7 days late, penalty withheld | Cash |
| 14 | 10 units rejected, PO partly served | Check |
| 15 | Rejected units and a second line | Cash |
| 16 | Three lines, price variance and discount | Check |
| 17 | Large order (₱143,200) | Check |
| 18 | Small order, no withholding | Check |
| 19 | Two deliveries, late and discounted | Check |
| 20 | Two deliveries, rejected units, variance, discount, late | Cash |

### Test: 20 agents' sales to the books (`SalesToLedgerIT`)

`backend/src/test/java/ph/gov/pcso/fas/accountsreceivable/internal/SalesToLedgerIT.java`, run on SQL Server. Each run has its own area, region, branch, agents and bank accounts, and goes through these steps:

1. Sales uploaded, approved and allocated to the Prize, Charity and Operating funds.
2. Advance sales recognised at their draw.
3. Fee and penalty charged, where the scenario has them.
4. Bank remittances uploaded, approved and applied.
5. Residual written off, where the scenario has one.
6. Collections transferred to the funds' own accounts.

It then checks the following:

- **Journals:** one or more posted, numbered, balanced system journals for each step, linked to their source documents.
- **Ledger:** it equals the journal lines.
- **Trial balance:** the figures the statements read balance **fund by fund** for the branch, and receivable, revenue, deferred advance sales, deductions, collections not yet transferred, fund bank accounts, agent credit, write-off, fee and penalty income hold the expected amounts.
- **Subledger:** the agents' subsidiary ledger and the AR balance report agree with the GL receivable, fund by fund.
- **Conservation:** remitted + written off + still open = owed + excess.

| # | Scenario |
|---|---|
| 1 | One drawn sale, exact remittance |
| 2 | Sale with deductions, exact |
| 3 | Two days, one remittance |
| 4 | Two days, a remittance per day |
| 5 | Advance sale drawn yesterday, recognised |
| 6 | Advance sale for a future draw stays deferred |
| 7 | Short by 0.50, residual written off |
| 8 | Short by 0.75 with deductions, written off |
| 9 | Short by 250.00, stays open (above the write-off limit) |
| 10 | Excess of 120.00 kept as agent credit |
| 11 | Unknown agency, then assigned |
| 12 | Exact, Charity Fund transferred |
| 13 | Exact, Charity and Prize transferred |
| 14 | Returned-check fee, then remitted |
| 15 | Overdue 40 days, penalty, then remitted |
| 16 | Penalty and fee, then remitted |
| 17 | Five days of sales, transfers |
| 18 | Drawn and advance, short 0.30 written off, Charity transferred |
| 19 | Two agents, one short 0.40 written off |
| 20 | Deductions, advance, fee, short, write-off, transfers |

The first run failed 7 of the 20. The failures were the dropped postings in gap 4 above (runs 3, 4, 13, 17 and 20 posted only one sales day; run 18 lost its advance recognition; run 16 lost its penalty), not errors in the test.

## 4. Reports along these processes

| Process | On screen | Printable / exported (document type) | Not produced yet |
|---|---|---|---|
| APP / PPMP | APP vs actual | — | APP and PPMP in the GPPB format, "as of" date (CL-020) |
| PR | PR register by category and status, daily status | — | PR form (Appendix 60) |
| Canvass | Top-10 lowest prices | — | Abstract of Quotations |
| PO | PO monitoring (open, served, partly served, late) | `PO_SUMMARY`, `CNAS` | PO form (Appendix 61) |
| Delivery | IAR monitoring | `INSPECTION_ACCEPTANCE_REPORT`, PAR, ICS, Property Card | — |
| Invoices | Match exceptions, billing age | — | Debit memo |
| Vouchers | Vouchers, aging, supplier ledger, by fund, withheld | `DISBURSEMENT_VOUCHER`, `DV_WITH_CHECK`, `BIR_2307`, `BIR_2306`, Form 2000, `TAXES_WITHHELD_SCHEDULE`, `BOOK_PURCHASE_JOURNAL`, BIR returns and alphalist | ORS / BURS |
| Payments | Check status, cash position, cash requirement, funds sources and application | `CHECK`, `CHECK_DISBURSEMENTS_RECORD`, `CASH_DISBURSEMENTS_RECORD`, `REPORT_OF_CHECKS_ISSUED`, `REPORT_OF_CASH_DISBURSEMENTS`, `STALE_CHECKS_LIST`, `CHECKS_DISBURSED_REPORT`, `TRANSMITTAL_SLIP`, positive pay CSV | LDDAP-ADA |
| AP ledger | AP ledger by day, posting proof | `GL_POSTINGS_SUMMARY`, `SUPPLIER_CONFIRMATION`, `SUPPLIER_MASTER_LIST` | — |
| Sales and revenue | Allocation, fund distribution, advance sales, forfeitures | Allocation CSV | — |
| AR | AR balance, aging, daily monitoring, exceptions, agent ledger, agents by office | `agent-masterfile.csv`, `AR_WRITE_OFF_REQUEST`, `AR_WRITTEN_OFF_ACCOUNTS`, `LIQUIDATION_REPORT`, `EMPLOYEE_ADVANCE_STATEMENT`, `OFFICER_CLEARANCE` | Agent statement of account; letter print template; Float / Not-on-Us (in worktree) |
| Billing | Bills, aging, statements | E-bill, e-invoice, e-receipt, statement of account | — |

Every list can also go through the ad hoc report builder (`/ad-hoc-reports`) and the Export menu (Excel, CSV, PDF). The "Report by" filter on AR, AP, billing and budget slices the figures by the reporting dimensions (TOR 1.2).

---

## 5. Configuration

There are three kinds of configuration, and the processes above need all three before they run on a clean database.

### 5.1 What has to exist before the processes run (none of it is seeded)

| Item | Where it is set | Used by |
|---|---|---|
| **Posting rules** (event/role → account, by fund and subtype, from a date) | `/posting-rules`, maker-checker | Every GL entry in sections 1–3. Event/roles needed: `INVENTORY/STOCK`, `IAR/SUSPENSE`, `AP_MATCH/*`, `AP_VOUCHER/*`, `CHECK/*`, `CASH_DISBURSEMENT/CASH`, `SALES/*`, `REMITTANCE/*`, `AR_PENALTY/INCOME`, `AR_FEE/INCOME`, `AR_WRITE_OFF/*`, `AR_ALLOWANCE/*`, `CASH_ADVANCE/*`, `COLLECTION/*`, `BILLING/*` |
| **Number series** and their formats (`numbering.<CODE>.format`) | `/numbering` and Configuration | PURCHASE_REQUEST, PURCHASE_ORDER, IAR, PURCHASE_RETURN, PROPERTY_NUMBER, PAR, ICS, PAYMENT_REQUEST, DISBURSEMENT_VOUCHER, AR_LETTER, CASH_ADVANCE, ORDER_OF_PAYMENT, CASH_RECEIPT, DEPOSIT_SLIP, E_BILL, E_INVOICE, E_RECEIPT, BILL_CREDIT_NOTE, BILL_DEBIT_NOTE (AP_CONFIRMATION creates itself) |
| **Approval routes** (steps, amount bands, permissions) | `/workflow` | One step each today; five levels wait on CL-016 |
| **Budget lines and control mode** | `/budget`, `budget.control-mode` | PR, PO, IAR, DV, liquidation |
| **Validation rules** | `/validation-rules` | PR, PO, IAR, RFP, DV, check, agent, remittance, advance |

Demo values for all of these are in `backend/src/test/java/localportal/DemoData.java` and its companions. They are what the :8181 portal runs on.

### 5.2 Settings with a form (57)

Each one is effective-dated, proposed by one person and approved by another on `/configuration`. Each carries a form and a cited example. Some modules use a placeholder until PCSO approves its own value: billing and petty cash do, and so does the write-off policy, for its preview. Revenue placeholders are only offered on the form, not used. The AR settings have **no value in force**, so their steps are refused or held until one is approved.

<!-- generated from the ConfigSchema registrations; see docs/phase1/process-inventory.md §5.4 -->
**Payables, procurement and suppliers** (Settings group AP)

| Setting | What it controls | Basis |
|---|---|---|
| `ap.budget-exempt-accounts` | Accounts vouchers may charge without a budget line | GAM for GCs Vol. I; PCSO budget policy (demo) |
| `ap.claim-types` | Kinds of claim and their supporting documents | COA Circular 2012-001 (documentary requirements for common government transactions) |
| `ap.dst` | Documentary stamp tax on retail receipts | NIRC Sec. 190 as amended by RA 10963 (TRAIN) |
| `ap.dv-fund-prefixes` | Fund prefixes in voucher numbers | COA Circular 2001-004 numbering of DVs; prefixes are PCSO's choice |
| `ap.late-delivery-penalty` | Penalty on late delivery | IRR of RA 12009 (New Government Procurement Act) Sec. 71.1.4, formerly RA 9184 IRR Sec. 68: 1/10 of 1% per day; rescission at 10% |
| `ap.lgu-shares` | LGU shares of the Charity Fund | EO 357 s. 1996 (lotto); 2020 STL Revised IRR Sec. 39 |
| `ap.match-tolerances` | Three-way match tolerances | COA Circular 2012-001; PCSO policy (demo values) |
| `ap.remittance-agencies` | Remittance reports per agency | NIRC Sec. 58; RA 8291; RA 9679; RA 11223; RA 11199 |
| `ap.withholding-agent` | PCSO as withholding agent (BIR Form 2307) | RR 2-98 Sec. 2.58; BIR Form 2307 |
| `ap.withholding-taxes` | Withholding taxes by supplier tax category | RR 2-98 as amended (incl. RR 11-2018); NIRC Secs. 57 and 114(C) |
| `proc.pr-categories` | Purchase request categories | TOR 24.1.4; PCSO policy (demo categories) |
| `sup.account-groups` | Supplier and claimant account groups | TOR 12.2-12.4, 12.9; PCSO policy (demo groups) |

**Receivables** (Settings group AR)

| Setting | What it controls | Basis |
|---|---|---|
| `ar.impairment-rates` | Expected credit loss rates of agents' receivables | PFRS 9 ¶5.5 simplified approach (provision matrix); rates are a demo until PCSO's study is approved |
| `ar.letter-templates` | Dunning and demand letter templates | COA Circular 2016-005 (demand letters before a write-off); wording is a demo until PCSO approves its own |
| `ar.penalty-rules` | Penalties and fees on agents | PCSO agency agreements (demo values); RA 1169 as amended |
| `ar.remittance-allocation` | Distribution of short and excess remittances | PCSO collection policy (demo); GAM for GCs Vol. I ch. 5 |
| `ar.writeoff-policy` | Write-off policy for receivables | COA Circular No. 2016-005 as amended by COA Circular No. 2023-008; recovery per COA Circular No. 2022-001 (demo values for PCSO to confirm) |

**Budget** (Settings group BUDGET)

| Setting | What it controls | Basis |
|---|---|---|
| `bud.expense-classes` | Expense classes of the budget registries | DBM UACS object codes; COA-DBM Joint Circular 2014-1 (registries of budget, utilization and disbursements) |
| `inv.ris-budget-control` | Funds whose requisitions are charged to the office budget | GAM for GCs Vol. I ch. 8 (RIS); PCSO budget policy |

**Revenue allocation** (Settings group REVENUE)

| Setting | What it controls | Basis |
|---|---|---|
| `rev.allocation-rules` | Revenue allocation per game | RA 1169 Sec. 6 as amended by BP 42 (55% prize, 30% charity, 15% operating) |
| `rev.forfeiture-treatment` | Forfeited prizes | RA 1169 Sec. 6 (forfeited prizes form part of the charity fund) |
| `rev.fund-distribution` | Further distribution of each fund | TOR 19.9; placeholder split until PCSO approves its own |
| `rev.recognition-points` | When each revenue stream is recognised | PFRS 15 ¶31-38 |

**Billing** (Settings group BILLING)

| Setting | What it controls | Basis |
|---|---|---|
| `bill.cashier-tax-codes` | Tax on cashier collections | NIRC Sec. 106-108; RR 16-2005 (VAT on sale of services and lease) |
| `bill.late-payment-penalty` | Penalty and fees on overdue bills | Civil Code Art. 2209 (interest on delay); placeholder rate until PCSO approves its own |
| `bill.payment-priority` | Order in which a payment settles charges | Civil Code Art. 1253 (interest before principal) |
| `bill.seller` | PCSO as seller on e-invoices | RR 7-2024 (invoicing requirements); RR 8-2022 (EIS) |
| `bill.statement-email-monthly` | Monthly e-mail of statements of account | PCSO policy (placeholder schedule) |
| `bill.tax-rates` | Taxes on bills | NIRC Sec. 106-108 as amended by RA 10963 (VAT 12%) |

**Cash, checks and bank reconciliation** (Settings group CASH)

| Setting | What it controls | Basis |
|---|---|---|
| `brec.download-format` | Bank transaction download format | TOR 18.3 (placeholder layout until PCSO confirms) |
| `cash.collection-rules` | Collections at the counter | COA Circular 2001-004; GAM for GCs Vol. I ch. 5 |
| `cash.investment-ecl-rates` | Expected credit loss rates of investments | PFRS 9 ¶5.5 (demo rates until PCSO's study is approved) |
| `cash.petty-cash-liquidation` | Petty cash advances and replenishment | GAM for GCs Vol. I ch. 6; COA Circular 97-002 (TOR 17) |
| `cash.petty-cash-rules` | Petty cash limits | GAM for GCs Vol. I ch. 6 (demo limit) |
| `cash.receipt-numbering` | Receipt numbers of a collecting office | COA Circular 2001-004; GAM for GCs Vol. I ch. 5 (accountable forms) |
| `checks.cash-requirement.buckets` | Cash requirement report: due buckets | TOR 15.1 (placeholder buckets until PCSO decides) |
| `checks.cash-requirement.due-date-rule` | Cash requirement report: due date of a voucher | TOR 15.1 (placeholder rule until PCSO decides) |
| `checks.fund-sources.cash-accounts` | Sources and application of funds: cash accounts | TOR 15.2 (placeholder until PCSO decides) |
| `checks.micr-brstn` | MICR routing numbers (BRSTN) of bank accounts | TOR 15.19; PCHC check standards (CICS) |

**General ledger, property and reporting** (Settings group GL)

| Setting | What it controls | Basis |
|---|---|---|
| `accounting.jev-numbering` | Journal entry voucher numbers | GAM for GCs Vol. I (JEV numbering per fund and journal) |
| `acct.code-structure` | Structure of account codes | COA Circular 2020-001 (Revised Chart of Accounts for GCs) |
| `acct.fx-rate-sources` | Sources of exchange rates | PAS 21; BSP reference rate (TOR 2.1.14) |
| `acct.fx-rate-tolerance` | Exchange rate change warnings | PAS 21; PCSO control (demo percentages) |
| `acct.fx-rate-types` | Rate type of each use | PAS 21 ¶21-23 (spot rate at the transaction date; closing rate for monetary items) |
| `acct.fx-revaluation-exclusions` | Accounts not revalued at period end | PAS 21 ¶23(b) |
| `acct.reciprocal-accounts` | Inter-branch reciprocal accounts | COA Circular 2020-001 (reciprocal accounts eliminated on consolidation) |
| `fa.asset-images` | Limits on property photos | PCSO policy (demo limits); RA 9470 for retention |
| `fa.depreciation-policy` | Start of depreciation | COA Circular 2017-004; PAS 16 ¶55 |
| `fa.disposal-modes` | Modes of disposal | COA Circular 89-296 (disposal of government property) |
| `fa.tag-fields` | Fields in the property tag's code | PCSO choice (property tags, TOR 22) |
| `fr.cash-accounts` | Cash and cash equivalents (statement of cash flows) | PAS 7 ¶6-9 |
| `fr.fund-utilization` | Fund utilization reports | RA 1169 Sec. 6 as amended by BP 42 |
| `fr.pfrs18-categories` | PFRS 18 categories of income and expenses | PFRS 18 ¶47-61 (effective 1 January 2027) |
| `tax.income-tax` | Income tax | PAS 12; NIRC Sec. 27(A) and (E) as amended by RA 11534 (CREATE) |

**Integrations** (Settings group INTEGRATIONS)

| Setting | What it controls | Basis |
|---|---|---|
| `intg.event-subscriptions` | Events sent to other PCSO systems | TOR 27 (integration); PCSO interface agreements (demo) |
| `intg.feeds.accounts` | Accounts the PCSO system feeds post to | COA Circular 2020-001 (Revised Chart of Accounts); demo accounts until PCSO confirms |

**Notifications** (Settings group NOTIFICATIONS)

| Setting | What it controls | Basis |
|---|---|---|
| `notifications.templates` | Notification message templates | TOR 8.1-8.2; RA 10173 (no personal data beyond what the notice needs) |

### 5.3 Settings the code reads that have **no form** (raw JSON only for administrators)

These are hand-off to-do 0 ("editable configurations"). The ones on the processes above are:

| Setting | Read in | Controls |
|---|---|---|
| `budget.control-mode` | `budget/internal/BudgetControl.java` | HARD or SOFT per fund (PR, PO, DV) |
| `ar.writeoff-threshold` | `accountsreceivable/internal/ArSettings.java` | Residual write-off limit when the policy has none |
| `ar.advance-bond-required` | `FidelityBonds.java` | Bond cover before a cash advance |
| `ap.input-vat-rate` | `PurchaseBookDocuments.java` | VAT rate on the purchase book |
| `ap.withholding-remittance-day` | `TaxesWithheldDocuments.java` | Due day for remitting withheld tax |
| `ap.daily-posting-review-days` | `DailyPostingProof.java` | Days allowed to review the posting proof |
| `ap.confirmation-second-request-days` | `SupplierConfirmations.java` | When a second confirmation request goes |
| `checks.reservation-minutes`, `checks.duplicate-window-days`, `checks.stale-after-months`, `checks.stale-after-days`, `checks.preparation-sla-hours`, `checks.preparation-sla-basis`, `checks.returned-uncashed-handling`, `checks.outside-payment-link-days`, `checks.cash-requirement.include-obligations` | `checkmanagement/internal/*` | Check batches, duplicates, stale period, preparation SLA, returned checks, outside payments |
| `fa.capitalization-threshold`, `fa.semi-expendable-low-value-limit` | `fixedassets/internal/FaSupport.java` | PPE versus semi-expendable after the IAR |
| `bill.collection-instructions`, `bill.eis-realtime`, `bill.eis-mandatory` | `billing/internal/BillSupport.java` | Bill wording and BIR EIS sending |
| `rev.prize-claim-days` | `revenueallocation/internal/Prizes.java` | Prize claim period before forfeiture |
| `intg.feeds.csis-max-per-letter` | `integration/internal/PcsoFeedPosting.java` | Feed posting batch size |

Outside these processes, the following also have no form: `accounting.adjustment-periods`, `accounting.closed-period-posting`, `accounting.year-end-equity-account`, `acct.fx-revaluation-auto-reverse`, `ops.retention-years`, and the `notifications.sms.*` keys.

### 5.4 How the tables in 5.2 were made

The tables come from the `ConfigSchema` registrations in each module's `*ConfigSchemas.java` (group, key, title, basis). The list in 5.3 is the setting keys found in the code that have no registration. Run the same comparison again after adding a form.

---

## 6. Gaps found, in order of effect on the processes

1. **Nothing is seeded:** posting rules, number series, budget control mode and the approval matrix. A clean installation cannot post or number until the configuration in 5.1 is approved. Decide whether to ship a seeded baseline from the demo values or a setup checklist.
2. **PPMP missing and the PR not tied to the APP** (TOR 24.1.1, 24.2.13, 24.3). A worktree, `inc-180-app-ppmp`, is in progress.
3. **Missing government forms:** PR, PO, Abstract of Quotations, ORS/BURS, LDDAP-ADA, debit memo, agent statement of account, and the letter print template.
4. **No obligation stage** for DVs without a PO, and **no close-short** for a partly served PO, which leaves commitments hanging.
5. **Framework call-offs** are never reversed and can be taken twice.
6. **Settings without forms** (5.3), led by `budget.control-mode` and `ar.writeoff-threshold`.
7. ~~**Manual where a job is expected:** penalty assessment, dunning batches, advance-sales recognition, applying agent credits.~~ **Closed 2026-12-16** (branch `claude/gap-ar-automation-24dc60`, migration V19_90): daily penalty assessment (no approval, see 3.6), weekly dunning drafts (release still approved), evening advance-sales recognition, and agent credits applied to later dues (CL-068c, see 3.3). Each AR job claims its day in `ar.scheduled_run` (once per day across nodes; a failed day is claimed again). Schedules are placeholder properties. Test: `ArAutomationIT` (each job runs once, posts, and the agent ledger agrees with the GL).
8. **Cross-module links:** cashier receipts do not settle agent AR or bills; customer write-offs do not close bills; `BillingApi` is unused; ADA payments outside FAS may be missing from the AP ledger and the posting proof.
9. **Uncommitted worktrees** `inc-180` to `inc-183` (APP/PPMP, AR uploads, short/excess remittances, Float/Not-on-Us). Their changes are not in this branch.
10. Small corrections: the wrong CL reference (CL-071) in `AnnualProcurementPlan.java`; CL-074(g) is stale about framework agreements; `AppItemImport` uses `LocalDate.now` instead of `BusinessClock`.
