# Increment 32: Shared document lifecycle and history

**Date:** 2026-10-26 · **Scope:** one document lifecycle across modules, and each document's status history (MP 5.2-01, 5.2-02). This is item 2 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-097. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Shared lifecycle | `documents.Lifecycle` defines the stages:<br>• the usual path: **Draft → Validated → Submitted → Pending approval → Approved → Posted**;<br>• the other stages: **Rejected, Returned for correction, Cancelled, Reversed, Failed, Pending reconciliation**.<br>Every module's own statuses map onto them, for example PAID → Posted, CANCEL_PENDING → Pending approval, HAS_ERRORS → Failed and UNMATCHED → Pending reconciliation. Audited actions map onto them too: JOURNAL_DRAFTED → Draft, DV_CANCEL_REQUESTED → Submitted. Modules keep their own status columns. | MP 5.2-01, 5.2-02 |
| Document history | `GET /api/v1/documents/timeline` gives a document's history in that vocabulary, in time order:<br>• each submission for approval;<br>• each step acted on, with who (and for whom, under a delegation) and the comment;<br>• each outcome;<br>• each audited event, under the document's ID and its number.<br>Its current stage is shown too. | MP 5.2 |
| Access | The document's read permission (journals `acct:journal:read`, vouchers `ap:dv:read`, IARs `inv:read`, declared by each module), or the audit permission. Other workflow types need the audit permission. | MP 15 |
| UI | **Show history** on journals, vouchers and IARs lists each event with its date and time (Manila), stage, what, who and the reason or comment, and the stage now. | MP §21 |

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 148 | pass |
| of which new: **LifecycleTest** (module statuses and audited actions onto the stages) | 1 | pass |
| SQL Server ITs from increments 1–31 | 183 | pass |
| **DocumentTemplatesIT**, new test:<br>• a journal drafted by the accountant and approved by the chief accountant shows Draft, Submitted, Pending approval and Approved, in time order;<br>• step 1 is approved by the Chief Accountant, and "Journal drafted" is by the Accountant;<br>• an AP clerk, an unknown workflow type and an empty request are refused. | 1 | pass |
| **Total** | **332** | **pass** |

Frontend: typecheck and 61 tests pass. The API contract covers 401 spec paths.

E2E: 30 tests, all passing. New: Olga opens an approved demo voucher and its history shows "DV drafted", "Sent for approval", step 1 approved, and the stage now.

## 3. Decisions

| Item | Decision | Note |
|---|---|---|
| One lifecycle | A shared vocabulary that module statuses map onto; no single status column across all tables | CL-097 (a) |
| History source | Workflow instances and the audit trail (already append-only and hash-chained); no new status table | CL-097 (b) |

No migration.

## 5. Next

The gap list continues with item 3: capitalized improvements and reclassification of fixed assets (MP-10.3-04).
