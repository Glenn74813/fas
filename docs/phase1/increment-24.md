# Increment 24: Inventory valuation, reconciliation and ad hoc reports

**Date:** 2026-10-26 · **Scope:** the unbuilt inventory reports:
- the inventory valuation (TOR 23.18);
- ad hoc reports (TOR 23.22(5));
- reconciliation across the warehouse hierarchy (TOR 23.25).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet:
- goods in transit between warehouses;
- item-level budget control on requisitions (TOR 23.2, CL-089 (d)).

The open points are in CL-089. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Valuation | As of any date, per item, warehouse and fund, from the stock ledger:<br>• the quantity, unit cost and value;<br>• subtotals per category with its costing method (FIFO or weighted average), and the total.<br>For today it also shows the cost layers on hand: received date, IAR, supplier, sales invoice, delivery receipt, batch and expiry, with items expiring within 90 days flagged. | TOR 23.18 |
| Reconciliation | As of a date, for one fund or all:<br>• **balances:** each item's running balance against its stock record and the sum of its movements, listing only what differs;<br>• **ledger:** the stock value per fund and `INVENTORY / STOCK` account against the general ledger, with the difference;<br>• **warehouses:** each warehouse's own stock and its total including sub-warehouses;<br>• **pending documents:** transfers, adjustments and returns not yet approved, which have moved nothing yet.<br>Notes explain categories without a ledger rule and what a difference can mean. | TOR 23.25 |
| Ad hoc | Movements of any range up to five years, grouped by any of item, category, warehouse, office, type, fund and month, and filtered by movement type. Each row gives quantity and value in and out, and the number of movements. | TOR 23.22(5) |
| UI | A **Valuation and reconciliation** tab on **Inventory**, with the three analyses and Print. | MP §21 |
| Demo portal | 25 of the 40 ordered boxes of ballpens are delivered and accepted (₱2,800); the rest stays to be received. | — |

**Permissions:** `inv:read`.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–23 | 172 | pass |
| **InventoryMovementsIT** (new test):<br>• **valuation:** pens received at 10.00 and 13.00 are valued at 230.00 (11.50 each) in two FIFO layers, with the supplier and both delivery receipts; as of yesterday nothing was on hand and no layers are shown;<br>• **reconciliation:** none of the test's items differ, the ledger difference is unchanged by the receipts, the warehouse total is 330.00, and a draft transfer is listed as pending;<br>• **ad hoc:** today's receipts by item and type give 20 pens, 230.00, in two movements; an unknown grouping is refused. | 1 | pass |
| **Total** | **316** | **pass** |

Frontend: typecheck and 53 tests pass. The API contract covers 361 spec paths.

E2E: 21 tests, all passing. New: Sol sees the demo ballpens valued at ₱2,800 with their delivery receipt, and a reconciliation with no differences and the HO-WH2 warehouse.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Valuation basis | The category's costing method, at cost | CL-089 (a) |
| Ledger comparison | Per fund and `INVENTORY / STOCK` account | CL-089 (b) |
| Transfers | Move on approval; no goods in transit | CL-089 (c) |

## 4. Migrations

None.

## 5. Next

1. The remaining billing items (recurring and consolidated billing, penalties and partial payments, payment history).
2. Multi-branch accounting and inter-branch reconciliation.
3. A reconciliation pass over the register.
