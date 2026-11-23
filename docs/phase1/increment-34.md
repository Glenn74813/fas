# Increment 34: Requisition budget, stock reservations and replenishment

**Date:** 2026-10-27 · **Scope:** item-level budget control on requisitions (MP 11-10), stock reservations, and procurement demand from the reorder list (MP 11-08). This is item 4 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-099. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Item-level budget on requisitions | Applies to the funds listed in the approved setting `inv.ris-budget-control` (none until PCSO approves a list; the validator accepts only active funds).<br>• **Submission:** the estimate (quantity × the item's average cost in the warehouse and fund) is pre-committed against the requesting office's budget for each item category's expense account (`INVENTORY/EXPENSE`). The fund's control mode applies: HARD refuses without an approved override, SOFT needs the requester's reason.<br>• **Issue:** up to the estimate it moves to actual. A cost above the estimate is charged as new consumption, and what was not used is released.<br>• **Rejection, return or cancellation:** releases it. | MP 11-10 |
| Budget preview | **Submit…** on a requisition shows the estimate and the available budget per expense account. It asks for a reason when a SOFT budget is exceeded and warns when a HARD one is. | MP 11-10 |
| Reservations | An approved requisition not yet issued holds its quantities, in the order of approval. A later requisition cannot be issued stock held for an earlier one (it can be issued what is free). Partial issue and approval are unchanged. **Stock held for approved requisitions** on the Requisitions tab shows, per warehouse and fund, the quantities on hand, held and free. | MP 11-08 |
| Procurement demand | **Draft purchase request for low stock** on the Items tab lists the items at or below their reorder or critical level. The officer chooses a warehouse, fund, PR category and quantities, and an estimated unit cost where there is no stock to average. A draft PR is saved in procurement (new published `PurchaseRequestApi`) for the warehouse's office, each line charged to the category's inventory account (`INVENTORY/STOCK`). It is then priced and submitted in procurement as usual. Supply officers may now draft PRs. | MP 11-08, TOR 23.17 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 148 | pass |
| SQL Server ITs from increments 1–33 | 185 | pass |
| **InventoryIT**, new tests:<br>• **Charity (HARD) budget.** An unknown fund in the setting is refused. With ₱1,000 for supplies, 4 reams at the ₱200 average pre-commit ₱800. 2 more (₱400) are refused. 1 ream rejected gives its ₱200 back. Issuing the 4 makes ₱800 actual and leaves ₱200. A draft PR for 5 reams is priced at ₱200 and charged to the inventory account. With no stock to average, an estimate is required (₱12.50 used).<br>• **Reservations.** 10 pens on hand, two approved requisitions of 6 (12 held, −2 free). The later one cannot take the 6 held for the earlier one but is issued 4; the earlier one is then issued its 6.<br>• The existing over-request test (approve 16, issue the 15 in stock) still passes. | 2 | pass |
| **Total** | **335** | **pass** |

Frontend: typecheck and 61 tests pass. The API contract covers 408 spec paths.

E2E: 32 tests, all passing. New: Sol drafts a PR for 50 reams of bond paper at ₱250 (none on hand, below the critical level) and sees 25 ballpens on hand in HO-WH2 under stock held for requisitions.

## 3. Migrations

`V6_2__requisition_budget_reservations.sql` adds:
- the setting `inv.ris-budget-control`;
- `inv.ris_budget`, the pre-committed estimate per requisition and expense account, with its budget line;
- `proc:pr:create` for the supply officer.

Only test databases have seen it; from now on it is append-only.

## 4. Next

The gap list continues with item 5: an inbound `Idempotency-Key` on retryable financial calls (MP-17-04), and server-side paging and sorting for long lists (MP-17-03, MP-21-02).
