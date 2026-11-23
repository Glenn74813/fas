# Increment 33: PPE improvements and reclassification

**Date:** 2026-10-26 · **Scope:** capitalized improvements and reclassification of PPE (MP 10.3-04). This is item 3 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-098. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Capitalized improvement | The property officer enters the date, the cost, the months added to the useful life (optional), what was improved and why it is capitalized, and a reference such as the voucher or contract. Routine repair stays an expense (repairs, increment 16).<br>On the chief accountant's approval (workflow **FA_ADJUSTMENT**), it:<br>• posts Dr `FA/ASSET` / Cr `FA/IMPROVEMENT_SOURCE` (the account the cost was first charged to, e.g. construction in progress) by class, fund and office;<br>• adds the amount to the asset's cost and the months to its life;<br>• sets later depreciation to spread the carrying amount less the residual value over the remaining life (as after an impairment). | MP 10.3-04 |
| Reclassification | To another active PPE class, with a reason and authority. On approval it moves the cost, the accumulated depreciation and any accumulated impairment from the old class's accounts to the new class's, and changes the class; the useful life is kept. Semi-expendable classes, the same class, and assets that are pending, rejected or disposed are refused. | MP 10.3-04 |
| Controls | One waiting adjustment per asset. Depreciation must be current up to the month before (checked again at approval). No depreciation run may be open at approval. The class must still be the same when approved. Each step is audited, and the property card shows IMPROVED and RECLASSIFIED. | MP 10.3 |
| UI | The property card has **Improvement** and **Reclassify** (for the property officer, PPE only), and a table of the asset's improvements and reclassifications with their status. They appear in **Approvals**. | MP §21 |
| Demo portal | Posting rule `FA/IMPROVEMENT_SOURCE` to 1-19 (construction in progress, demo). | — |

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 148 | pass |
| SQL Server ITs from increments 1–32 | 184 | pass |
| **PropertyOpsIT**, new test: a ₱60,000 asset with ₱11,400 depreciated.<br>• A zero amount and a user without the right are refused.<br>• A ₱6,000 improvement adding 12 months waits alone, the property approver cannot approve it, and the chief accountant approves it. The cost becomes ₱66,000, the asset account +₱6,000 and the source account −₱6,000. The monthly charge becomes (66,000 − 3,000 − 11,400) / 60 = ₱860.00 over the remaining 60 months.<br>• Reclassifying to the same class or to a semi-expendable class is refused; to an ICT class it moves ₱66,000 to that class's account and changes the class.<br>• The card shows IMPROVED and RECLASSIFIED. | 1 | pass |
| The existing impairment test (same depreciation rule, now shared; counted above) | — | pass |
| **Total** | **333** | **pass** |

Frontend: typecheck and 61 tests pass. The API contract covers 405 spec paths.

E2E: 31 tests, all passing. New: Pat opens the demo projector's card, enters an improvement and is told to run depreciation first; the Reclassify dialog explains what moves.

## 3. Migrations

`V6_1__asset_improvements_reclassification.sql` adds:
- `fa.asset.improvement_cost`;
- the event types IMPROVED and RECLASSIFIED;
- `fa.asset_adjustment`, with one pending per asset;
- workflow FA_ADJUSTMENT, approved with `fa:impairment:approve`.

Only test databases have seen it; from now on it is append-only.

## 4. Next

The gap list continues with item 4: an item-level budget check on requisitions (MP-11-10), and stock reservations with purchase requests from reorder points (MP-11-08).
