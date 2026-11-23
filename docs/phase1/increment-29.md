# Increment 29: Register pass and bank reconciliation records

**Date:** 2026-10-26 · **Scope:** a reconciliation pass over the requirements register, then the most central gap it found: kept and reviewed bank reconciliations (MP 6.3-07) and safer matching (MP 6.3-08).

**Status:** built and tested on SQL Server 2025 (§3). The open points are in CL-094. Nothing is `VERIFIED` in the register.

## 1. Register pass

The register has 593 rows. Before this pass:
- 394 were in progress;
- 119 were not started;
- 42 were designed;
- 38 were blocked.

Most open rows are contract, training, manual and project-governance items (MP §23–26, TOR 29–30, narrative V–XV). These are deliverables, not software, and stay as they are. The 38 blocked rows still wait for PCSO: formats, file specifications, policies or hardware (CL-002, CL-017, CL-020, CL-023, CL-025, CL-031, CL-033, CL-039, CL-048–CL-052 and others).

The 38 functional rows were checked against the code:

| Finding | Rows | Action |
|---|---|---|
| Already covered | MP-6.2-03 (multi-step workflows plus two check signatories), MP-11.1-03 (FIFO and average costing reconciled to the GL), MP-21-08 (no authoritative frontend totals), TOR-20.2 (actual charges per fund), TOR-27.3.5 (REST API in the OpenAPI spec), MP-4.4-08 (source references and import batch IDs) | Moved to in progress with evidence (`inc28b-notes.csv`) |
| Built in this increment | MP-6.3-07, MP-6.3-08 | §2 |
| Partly built | MP-10.4-01 (IAR without the COA layout or a print log), MP-11.2-11 (cost layers without age buckets), MP-12.2-05 (several POs per PR, no framework agreements), MP-13.1-03 (approved billing templates, no version history), MP-21-01/02/04/05/07/09 (UI depth), MP-5.2-01/02 (lifecycles per document type, not shared), MP-5.6-20/21 (trends and comparatives, no GL variance or ad hoc builder), TOR-1.22, TOR-22.2.4, TOR-22.3.2, TOR-22.3.4, TOR-27.3.3, MP-17-03, MP-17-04 | Left open; listed in §5 |
| Missing | MP-8.1-10 (revenue allocation recalculation), MP-10.3-04 (improvements and reclassification), MP-11-08 (reservations), MP-11-10 (item-level budget on requisitions), TOR-1.12 (user-defined validation rules), TOR-13.8-05 and TOR-25.1.15-03 (AP and AR ad hoc reports), TOR-14.3 (supplier confirmation letters, format from PCSO), TOR-22.2.1, TOR-22.2.2, TOR-22.4.6 | Left open; listed in §5 |
| External | MP-14-02/03/04 (payment gateway: needs a provider) | Blocked |

## 2. What was built

| Area | Delivered | Register |
|---|---|---|
| Kept reconciliations | *Send for review* keeps the reconciliation as of a date (bank and book balances, outstanding checks, deposits in transit, items not yet booked, difference), exactly as prepared, and sends it to a reviewer who is not the preparer (workflow **BREC_RECON**, `brec:recon:approve`).<br>• The bank's balance must be known.<br>• A difference must be explained.<br>• Only one reconciliation may wait for review per account. | MP 6.3-07, TOR 18 |
| Completion and history | An approved reconciliation is **completed**: its statement lines can no longer be unmatched, and the next one must be dated after it. A returned one can be prepared again. **Reconciliations kept** lists each one with its status, preparer and reviewer, and shows the statement as it was kept. | MP 6.3-07 |
| No silent force-matching | A bank credit is matched to a deposit automatically only when it is the **only** deposit in transit of that amount; otherwise the line waits for a person to choose. Checks still match on check number and amount. | MP 6.3-08 |
| Undoing a match | *Undo match* needs a reason. It makes the check outstanding or the deposit in transit again and unmatches the line, keeping who, when and why on the line and in the audit trail. Lines in a completed reconciliation cannot be undone. | MP 6.3-08 |
| UI | **Bank reconciliation** gains *Send for review*, *Undo match* and the **Reconciliations kept** tab with a printable view of each kept statement. Reconciliations appear in **Approvals**. | MP §21 |
| Demo portal | A statement for HO-OPR-01 (opening funds and a ₱250 service charge) for Tess to match, undo and send for review. | — |

## 3. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–28 | 180 | pass |
| **BankReconAndPettyCashIT**, new test:<br>• with two deposits of 1,500, the bank's 1,500 credit is not matched automatically;<br>• a manual match to the wrong deposit is undone (a blank reason is refused) and the deposit is in transit again;<br>• the difference of 90 from a misprinted balance must be explained;<br>• a second submission is refused while one waits, and the preparer cannot approve;<br>• once approved, the history shows it completed by the chief accountant, and the kept statement still lists the other deposit;<br>• the line can no longer be undone, the next reconciliation must be later, and an AP clerk cannot see the history. | 1 | pass |
| **Total** | **324** | **pass** |

Frontend: typecheck and 60 tests pass. The API contract covers 392 spec paths.

E2E: 27 tests, all passing. New: Tess books the opening line, undoes it with a reason, books it again and sends the reconciliation for review with an explanation; it is listed as waiting for review.

## 4. Migrations

`V5_8__bank_reconciliation_records.sql` adds:
- `brec.reconciliation`, with one pending per account and a difference only with an explanation;
- the unmatch columns on `brec.statement_line`;
- the permission `brec:recon:approve`;
- workflow BREC_RECON.

Only test databases have seen it; from now on it is append-only.

## 5. Next (software gaps from the register pass, most central first)

1. Revenue allocation recalculation through an approved reverse-and-rerun (MP-8.1-10).
2. A shared document lifecycle and status history (MP-5.2-01/02).
3. Capitalised improvements and reclassification of fixed assets (MP-10.3-04).
4. Item-level budget on requisitions (MP-11-10), and stock reservations with purchase requests from reorder points (MP-11-08).
5. An inbound `Idempotency-Key` on retryable financial calls (MP-17-04), and server-side paging and sorting for long lists (MP-17-03, MP-21-02).
6. GL trend and variance reports with a GL ad hoc builder (MP-5.6-20/21), and AP and AR ad hoc reports (TOR-13.8-05, TOR-25.1.15-03).
7. One versioned template registry (TOR-1.22, MP-13.1-03), and user-defined validation rules (TOR-1.12).
8. Smaller items: the inventory aging report, framework agreements, the IAR layout and print log, the approval date shown in the UI, export, asset images, property alerts and downloads, and an automated accessibility check.
