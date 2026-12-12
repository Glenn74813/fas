# Baseline approval matrix and business calendar (increment 72, V9_2)

TOR 1.17, 1.18, 23.4, 24.1.3, 24.2.2; client decision CL-016 (thresholds, levels and SLAs are PCSO's to set).

## Status

Migration V9_2 seeds the matrix below as **versions proposed for PCSO's approval**, effective 1 January 2027, without
a proposer, so any Workflow Approver may approve or reject them on **Approval workflows**. Until PCSO approves them, the
routing in force stays as it was (one level per document). The amounts, levels and hours are **demo values** drawn
from common government practice. They are not PCSO policy. The demo portal puts a copy in force from the day it loads
(`WorkflowDemo`).

SLA hours are **working hours** of the business calendar: office hours on working days, without weekends, holidays or
work suspensions. A day has 8 working hours (08:00–17:00 less the 12:00–13:00 break). The hours follow the processing
times of the Ease of Doing Business Act (RA 11032, as amended): 3 working days for simple transactions, 7 for complex
ones and 20 for highly technical ones. One approval level is a part of one transaction, so it gets 1 to 3 working days.

## Matrix

"From" is the document amount from which the level applies (a level without an amount applies to every document).
Every level sends a reminder to its approvers at 75% of its SLA. At the due time, holders of the "escalates to"
permission may also act and are notified. After that, the tiers fire.

| Document | Level | Who approves (permission) | From (PHP) | SLA (h) | Escalates to | Tiers |
|---|---|---|---|---|---|---|
| Disbursement voucher (AP_DV) | 1 Accounting certification (Box B) | ap:dv:approve | any | 16 | Finance Head | 24 h notify workflow administrators, every 8 h; 32 h reassign to the Finance Head |
| | 2 Finance Head | wf:level:finance-head | 500,000 | 16 | AGM | 24 h notify the GM |
| | 3 AGM, Corporate Services | wf:level:agm | 5,000,000 | 24 | GM | 32 h notify the GM, every 8 h |
| | 4 General Manager (Box C) | wf:level:gm | 20,000,000 | 24 | none | 32 h notify workflow administrators, every 8 h |
| Request for payment (AP_RFP) | 1 Department | ap:rfp:approve | any | 16 | Finance Head | 24 h notify, every 8 h |
| | 2 Finance Head | wf:level:finance-head | 1,000,000 | 16 | AGM | none |
| Purchase request (PROC_PR) | 1 PR approval | proc:pr:approve | any | 16 | Finance Head | 24 h notify, every 8 h |
| | 2 Finance Head | wf:level:finance-head | 1,000,000 | 16 | AGM | none |
| | 3 AGM | wf:level:agm | 10,000,000 | 24 | GM | none |
| Purchase order (PROC_PO) | 1 PO approval | proc:po:approve | any | 16 | Finance Head | 24 h notify, every 8 h |
| | 2 Finance Head | wf:level:finance-head | 1,000,000 | 16 | AGM | 24 h notify the GM |
| | 3 AGM | wf:level:agm | 5,000,000 | 24 | GM | none |
| | 4 General Manager | wf:level:gm | 50,000,000 | 24 | none | none |
| Fund transfer (CASH_FUND_TRANSFER) | 1 Treasurer | cash:transfer:approve | any | 8 | Finance Head | 12 h notify, every 4 h |
| | 2 Finance Head | wf:level:finance-head | 10,000,000 | 8 | GM | none |
| | 3 General Manager | wf:level:gm | 100,000,000 | 16 | none | none |
| Journal (ACCT_JOURNAL) | 1 Accounting review | acct:journal:approve | any | 16 | Finance Head | 24 h notify, every 8 h |
| | 2 Finance Head | wf:level:finance-head | 1,000,000 | 16 | none | none |
| Bill cancellation (BILL_CANCEL) | 1 Cancellation | bill:cancel:approve | any | 16 | Finance Head | 24 h notify, every 8 h |
| | 2 Finance Head | wf:level:finance-head | 1,000,000 | 16 | none | none |
| Check signing (CHK_SIGN) | 1 Countersignature | chk:check:sign1 | any | 8 | none | 12 h notify, every 4 h |
| | 2 Principal signature | chk:check:sign2 | any | 8 | none | 12 h notify, every 4 h |
| | 3 Third signatory | chk:check:sign3 | 5,000,000 | 8 | none | 12 h notify, every 4 h |
| Petty cash fund (CASH_PETTY_FUND) | 1 Finance Head | cash:pcf:approve | any | 24 | none | 32 h notify the AGM, every 8 h |
| Grant, grant income, leave accrual, income tax, disclosure, statement note (RPT_*) | 1 Controller | rpt:statement:approve | any | 24 | none | 32 h notify the AGM, every 8 h |

"Notify" without a named target means the holders of `wf:task:reassign` (workflow administrators), who can reassign
the task. The Finance Head level is held by the Controller role (`CONTROLLER`). The AGM and GM levels are held by the
new roles `AGM_CORPORATE` and `GENERAL_MANAGER`. The third check signature is held by `CHECK_SIGNATORY_3`.

The new workflows CHK_SIGN, CASH_PETTY_FUND and RPT_* are in force from V9_2 with the approvals these documents
already had: two signatures in order, the Finance Head (Controller) for a fund, and the Controller for reporting
documents.

## Rules kept at every level

- The preparer never approves (SOD-01). One person acts on only one level of a document (SOD-02). Each check signature
  is by a different person, never the preparer (SOD-04).
- Who decided each level and when is recorded (`wf.approval_task.acted_by`, `acted_at`), with the reminders,
  escalations and tier firings in `wf.task_escalation`. Each is also in the audit log.
- Documents already in approval keep the version they started with.

## Business calendar

- **Office hours** (`wf.office_hours`): baseline 08:00–17:00, break 12:00–13:00, Monday to Friday, effective
  1 January 2026 (earlier dates use the same hours). A change is proposed and approved by another person (SOD-06) and takes effect from its date.
- **Holidays** (`wf.business_holiday`): date, name, kind (regular holiday, special non-working day, work suspension),
  the proclamation or memorandum circular, proposer and approver. Removal is approved as well.
- The demo loads the holidays of 2026 (Proclamation No. 1006, s. 2025) and 2027 (Proclamation No. 1427, s. 2026).
  Eid'l Fitr and Eid'l Adha are proclaimed separately each year and are added when announced. A special working day
  (EDSA People Power Revolution Anniversary, 25 February 2026) is a working day and is not entered.

## SLA report

`GET /api/v1/workflow/reports/sla?from&to&documentType&stepName&approverId&orgUnitId&groupBy` (also `.csv` and
`.xlsx`), permission `wf:report:read`. For the levels opened in the period (withdrawn ones excluded), it shows: count,
decided and open; average and median turnaround in working hours; the share decided by the due time among levels that
have an SLA and are decided or past due; breaches (decided late, or open past the due time) listed one by one; and
the counts escalated and reminded.
