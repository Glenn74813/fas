# Phase 4 · Increment 12: Inventory movements, counts, returns and discounts

**Date:** 2026-10-23 · **Scope:** transfers between warehouses, stock adjustments, physical counts that post their differences, purchase returns to suppliers, and purchase discounts on supplier invoices (TOR 22.4.8, 23.20, 23.22(1), 23.25).
**Status:** built and tested on SQL Server 2025 (§2). Not yet built:
- Returning goods that were already invoiced, or are already paid. That needs a debit memo / supplier receivable (CL-077).
- Closing a PO short when no replacement will come.
- Barcode scanning for counts (TOR 23.20, 22.4.11).
- The COA layouts of the RPCI, the warehouse transfer report and the return slip.
- PPE and semi-expendable property (next).

Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Stock ledger | Every stock change goes through one ledger. Each movement appears on the stock card by type: receipt, issue, transfer, adjust or return. A stock layer keeps its receipt date and unit cost when it moves, so FIFO issues in the same order in the new warehouse. A return can take its goods from the layers of the delivery being returned. | MP-11-03 |
| Transfers | The supply officer prepares a transfer between two warehouses for one fund: items, quantities and purpose, checked against stock on hand. It is numbered `STOCK_TRANSFER` on submission and approved by the inventory approver (`INV_TRANSFER`).<br>On approval the stock leaves at cost and arrives at the same cost, with batch, expiry, supplier and delivery receipt carried along. When the two warehouses belong to different offices, the GL moves the value between them (Dr/Cr `INVENTORY/STOCK`). | TOR 23.25 · MP-11-03, 11.2-08 |
| Adjustments | Lost or damaged stock leaves at cost: Dr `INVENTORY/ADJUSTMENT_LOSS` / Cr inventory. Found stock or a correction enters at a stated cost, or at the average cost on hand: Dr inventory / Cr `INVENTORY/ADJUSTMENT_GAIN`. A reason is required. Numbered `STOCK_ADJUSTMENT` and approved by the chief accountant (`INV_ADJUSTMENT`). | MP-11-03 |
| Physical counts | Opening a count for a warehouse and fund records what the system holds of every item. Only one count per warehouse and fund can be in progress at a time.<br>The count team enters what they found: 0 for an item not found, and items not on the sheet with their cost. The count sheet shows system and counted quantities, the difference and its value.<br>Submission needs every line counted; the count is numbered `PHYSICAL_COUNT` and goes for approval (`INV_COUNT`). Approval posts all differences as one adjustment. **If stock of a counted item moved after the count opened, approval is refused.** | TOR 23.20, 23.22(1) · MP-11-04, 11.2-01 |
| Purchase returns | From an accepted IAR, the supply officer returns part or all of a line, up to what has not been returned. It is numbered `PURCHASE_RETURN` and approved by the inventory approver (`INV_RETURN`). On approval:<br>• stock goods leave from **that delivery's own layers**;<br>• the goods-received suspense is reversed at the PO price; any difference from the cost taken out of stock goes to adjustment gain or loss;<br>• a non-stock line reverses its charge instead;<br>• the PO line counts the quantity as undelivered again, so the PO is partially served and a replacement can be received;<br>• the budget moves back from actual to commitment.<br>**Goods already invoiced cannot be returned this way**: accounts payable refuses the return on submission and again on approval. The receipts that invoices are matched against are net of returns. | TOR 22.4.8 · MP-10.2-05 |
| Purchase discounts | Each supplier-invoice line can carry the discount the supplier states; the line pays its amount less the discount. The match reports a discount as large as the line. On approval the discount is credited to `AP_MATCH/DISCOUNT` and released from the budget at actual, so the voucher pays, and the budget disburses, the discounted amount. | TOR 22.4.8 · MP-10.2-05 |
| UI | Inventory has new tabs:<br>• **Transfers, adjustments, returns**: one list per type; new transfer, new adjustment (remove or add), and return goods (pick an accepted IAR, see what can still be returned); printable views.<br>• **Physical counts**: open a count, the count sheet with items found, submit.<br>The supplier-invoice editor gains a discount column. Approvals label and link the four new workflows. | MP §21 |
| Demo portal | A second supply room (HO-WH2); demo accounts and rules for inventory losses (5-07), overages (4-07) and purchase discounts (4-06); demo number series for transfers, adjustments, returns and counts. | — |

**Not seeded (PCSO must approve before use):** the four number series and their formats; the `INVENTORY/ADJUSTMENT_LOSS`, `INVENTORY/ADJUSTMENT_GAIN` and `AP_MATCH/DISCOUNT` rules; approvers beyond one level.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 126 | pass |
| SQL Server ITs from increments 1–11 (ThreeWayMatchIT now 6) | 113 | pass |
| **InventoryMovementsIT** (new), transfers and adjustments:<br>• Pens received 10 at 10.00 and then 10 at 13.00. A transfer of 15 to another office's warehouse is valued at 165.00: 65.00 stays and 165.00 moves in the GL. A transfer above stock is refused.<br>• Removing 12 there costs 126.00 (10 × 10 + 2 × 13): the FIFO layers survived the transfer.<br>• Adding 2 found at 13.00 is valued at 26.00. An addition with no cost and nothing on hand is refused.<br>• The preparer cannot approve their own adjustment. | 1 | pass |
| **InventoryMovementsIT** (new), physical count:<br>• The sheet lists what is on hand; a second open count is refused; submission with an item uncounted is refused.<br>• Counted 9 of 10 pens and 5 of 4 reams: shortage 10.00, overage 200.00. On approval adjustment `SA-…` posts loss 10.00 and gain 200.00, and paper is 5 reams / 1,000.00.<br>• A second count whose items moved after it opened cannot be approved; the message names the item. | 1 | pass |
| **InventoryMovementsIT** (new), purchase return:<br>• A PO of 20 pens and a service is served.<br>• Returning 21 is refused. Returning 5 pens and the service gives 50.00 out of stock at the delivery's cost, suspense −700 → −150, the service charge reversed to 0, and budget actual 150 with commitment 550.<br>• The PO is partially served with 5 to deliver; the receipt net of the return is 15 / 150.00, and 15 can still be returned. | 1 | pass |
| **InventoryMovementsIT** (new), the four workflows are registered. | 1 | pass |
| **ThreeWayMatchIT** (new tests):<br>• A discount as large as the line is an exception. A discount of 25.00 on 500.00 pays 475.00, credits discount 25.00, sets budget actual to 475.00, and the voucher and payment are 475.00.<br>• After 4 of 10 pens are returned, invoicing 10 is not received but 6 matches; once invoiced, a further return is refused. | 2 | pass |
| **Total** | **243** | **pass** |

Frontend: typecheck and 35 tests pass (new: adjustment signs, items still to count, the lines total less discounts).

**Checked in the portal:**
1. Sol received the demo PO in full (₱6,880; Ike accepted it).
2. Transfer **ST-OPERATING-2026-00001** of 10 boxes from HO-WH1 to HO-WH2 (₱1,120; Ina approved). Adjustment **SA-OPERATING-2026-00001**: 2 pads damaged, ₱160 (Carla approved).
3. Sol opened a count of HO-WH1 in the UI: 28 pads and 30 boxes expected. Entered 28 pads and 29 boxes, plus 3 reams of A4 found at ₱250. The sheet showed shortage ₱112 and overage ₱750. Submitted as **PC-OPERATING-2026-00001**, approved by Carla from Approvals, posted as **SA-OPERATING-2026-00002**.
4. Trial balance: inventory 7,358, equal to the stock summary (2,240 + 750 + 3,248 + 1,120); losses 272; overages 750.
5. Sol returned 2 boxes from the IAR in the UI as **RTS-OPERATING-2026-00001**, approved by Ina:
   - ₱224 out of stock;
   - inventory 7,134 and goods-received suspense −6,656;
   - the PO partially served with 2 boxes to deliver;
   - budget commitment 224 and actual 6,656.
6. The supplier-invoice editor then pre-filled 38 boxes (40 less the 2 returned) and showed the discount column.

**Found while testing:**
1. A filtered unique index with `OR` is not allowed in SQL Server; it now uses `IN`.
2. The discount check constraint compared against the line amount before matching had set it. The rule moved to the match, as an exception.
3. During approval, a return counted itself as already returned (with no value yet). It is now applied before it is marked approved.
4. The stale-count check compared timestamps through two different time-zone conversions. It now uses a JPA query.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Transfers | At cost, FIFO layers kept; GL only between offices; no budget effect | CL-077 |
| Adjustment valuation | Removals at cost; additions at stated cost, else average on hand | CL-077 |
| Count control | Refused if counted items moved after opening (no warehouse freeze) | CL-077 |
| Returns | Only goods not yet invoiced; from the delivery's layers; PO reopened; budget back to commitment | CL-077 |
| Discounts | Per invoice line; own account; budget released | CL-077 |

## 4. Migrations

`V4_3__inventory_movements.sql`:
- `inv.stock_document` and its lines, covering transfers, adjustments and returns;
- `inv.physical_count` and its lines;
- the new stock-card movement types;
- `discount` on `ap.supplier_invoice_line`;
- permissions and the four workflows.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **PPE and semi-expendable property** (TOR 22): property cards, PAR/ICS, depreciation, transfers, disposal.
2. **Billing and e-invoice** (TOR 26).
3. Debit memos for returns after invoicing and PO short-closing, once PCSO confirms the process (CL-077).
