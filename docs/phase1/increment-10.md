# Phase 4 · Increment 10: Inventory and receiving

**Date:** 2026-10-23 · **Scope:** deliveries against purchase orders, inspection and acceptance (IAR), the item master, warehouses, stock in cost layers, requisition and issue (RIS), stock cards and inventory reports (TOR 23, 22.4.1, 22.4.2, 22.4.10).
**Status:** built and tested on SQL Server 2025 (§2). Not yet built:
- **Three-way match into the voucher (next).** Until it exists, don't enter a voucher by hand for a PO's deliveries: it would charge the budget again and leave the suspense account uncleared (CL-075).
- Purchase returns and discounts (TOR 22.4.8).
- Inter-warehouse transfers and adjustments.
- Physical count / RPCI and barcodes (TOR 23.20, 23.22(1)).
- RSMI numbering.
- PPE and semi-expendable property (TOR 22).

Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Item master (new module `inventory`, schema `inv`) | Items with codes of up to 50 characters, name, description, category, unit, reorder point and critical level, active flag; changes audited.<br>**Categories** carry the approved costing method: **FIFO** or **moving weighted average**. The method changes only with approval (`INV_COSTING`) and only while none of the category's items is in stock, with the before and after audited. **Warehouses** belong to an office and can sit under another warehouse. | TOR 23.3, 23.8, 23.13–23.16, 23.25 · MP-11-01, 11-02, 11.1-01, 11.1-02 |
| Receiving (IAR) | From approved POs awaiting delivery, the supply officer records a delivery: delivery receipt and sales invoice numbers, date, warehouse, and per PO line the quantity delivered and the quantity accepted after inspection, with batch and expiry.<br>• A PO line never receives more than is undelivered, counting IARs not yet accepted.<br>• **The same delivery receipt cannot be received twice** (a rejected IAR frees it).<br>• Numbered `IAR` on submission.<br>**Acceptance** by the inspection officer (`INV_IAR`):<br>• Stock items enter the warehouse at the PO price, in the PO's fund.<br>• The PO lines are delivered, so the PO becomes partially served or served.<br>• The budget moves from **commitment to actual**.<br>• The GL records **Dr inventory** (per category) or the PR line's account for non-stock lines / **Cr goods received, not invoiced** (`IAR/SUSPENSE`).<br>Rejection voids the number and receives nothing. | TOR 22.4.1, 22.4.2, 22.4.10, 23.10 · MP-10.2-01…04 |
| Stock | Cost layers per item, warehouse and **fund**, with supplier, DR, SI, batch and expiry; balances; and a stock card line for every movement with the balance after it. Issues take quantities oldest first and are costed by the category's method; emptying stock gives up exactly what is left, so no centavo remains. | TOR 23.13, 23.19 · MP-11-03, 11-06 |
| Requisition and issue (RIS) | An office requests items from a warehouse, seeing what is on hand. The RIS is numbered `RIS`, approved (`INV_RIS`), then **issued by someone other than the requester** up to the approved quantities and the stock. Each issue posts **Dr supplies expense** for the requesting office / **Cr inventory**, per category. When an item falls to its reorder point or critical level, the supply officers get a notice (in-app, e-mail, SMS queue). | TOR 23.7, 23.9, 23.17, 23.23 · MP-11-07, 11-11, 11.2-03 |
| Reports | **Stock card / bin card** of an item as of a date: date, reference, PO/PR, office or supplier, DR/SI, batch/expiry, in, out, unit cost, balance quantity and cost. **Inventory summary** as of a date: quantity, weighted-average cost and total per item, warehouse and fund, with the last supplier, SI and DR. **RSMI** for a period. **Reorder list**. IAR and RIS views can be printed. | TOR 23.18, 23.19, 23.22(2)–(4), (6), (7) · MP-11.1-04, 11.2-02…06, 11.2-10 |
| Procurement link | New published `PurchaseOrderApi`: approved POs, their lines and remaining quantities, and recording deliveries. The PR view shows the **on-hand stock** of each line's item. | TOR 23.10, 23.12 |
| Roles | SUPPLY_OFFICER, INSPECTION_OFFICER, INVENTORY_APPROVER. The supply officer can't also be the inspector or the RIS approver (SOD-06). Requisitioners prepare RISs; the chief accountant approves costing changes. | F §4 |
| UI | **Inventory** page: items, receiving (POs awaiting delivery, delivery dialog, IARs), requisitions (new, submit, issue, cancel), reports (summary, stock card, RSMI), categories and warehouses (with costing change). Approvals link to IARs, RISs and costing changes. | MP §21 |
| Demo portal | Users **Sol** (supply), **Ike** (inspection), **Ina** (RIS approver); demo accounts and rules; two categories (one FIFO); the items; a supply room; one approved PO ready to receive. | — |

**Not seeded (PCSO must approve before use):** the IAR and RIS series and formats; the INVENTORY/STOCK, INVENTORY/EXPENSE and IAR/SUSPENSE posting rules; categories and their methods; items; warehouses.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: CostingTest 4) | 120 | pass |
| SQL Server ITs from increments 1–9 | 103 | pass |
| **InventoryIT** (new), receiving and issue:<br>• A PO of pens, paper and a service: 60 pens, 25 of 30 reams, and the service accepted. The PO is partially served; inventory is 5,600 in the GL; the service is charged to its account; suspense is −6,100; budget actual is 6,100 and commitment 5,400.<br>• The same DR is refused, and so is receiving more than is undelivered.<br>• A second PO at a higher price adds a second pen layer.<br>• An approved RIS for 70 pens and 10 reams is issued at FIFO 730.00 and average 2,000.00, with GL expense and inventory right.<br>• The stock card shows receipt, receipt, issue, ending at 10 / 130.00, with DR and batch.<br>• The reorder list and the notice are produced; summary and RSMI are right.<br>• Issuing more than is in stock is refused, and a partial issue is accepted. | 1 | pass |
| **InventoryIT** (new), rejection: a rejected IAR receives nothing and frees its DR, which is then received and the PO served; the requester cannot issue their own RIS. | 1 | pass |
| **InventoryIT** (new), costing control: a costing change is approved for an empty category and refused for one with stock. | 1 | pass |
| **InventoryIT** (new), access: roles that pick an office can read the org structure. | 1 | pass |
| **Total** | **227** | **pass** |

Frontend: typecheck and 30 tests pass.

**Checked in the portal:**
- Sol recorded **DR-77801** on the demo PO (25 of 40 boxes, 28 of 30 pads after inspection, ₱5,040). Ike accepted **IAR-OPERATING-2026-00001**, and the stock appeared.
- After a restart, a delivery was received and **RIS-OPERATING-2026-00001** (Ria, approved by Ina) was issued by Sol through the issue dialog: 10 boxes at ₱112 and 5 pads at ₱80. The stock card shows the receipt and the issue with balance 25 / ₱2,000.

**Found while checking:**
1. **Several roles that pick an office could not read the org structure:** requisitioners, the supply officer, the collecting and treasury officers, the treasurer, the budget officer and approver, the AR accountant, the procurement officer and the inventory approver. Their office lists were empty, so a requisitioner couldn't create a request or requisition from the screen. Granted in V4_1; an IT now checks it.
2. The demo PO helper didn't fill in a PR category once categories were approved. Fixed.
3. My own test arithmetic for the PO commitment was wrong (the code was right).

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Weighted average | Perpetual (moving) | CL-037, CL-075 |
| Stock per fund | Yes; an RIS issues the fund's own stock | CL-075 |
| IAR posting | Dr inventory or the line's account / Cr goods received not invoiced; budget commitment → actual | TOR 22.4.10, G §6 |
| Paying the supplier | Not yet linked (three-way match next) | CL-075 |
| RIS and budget | No budget movement on issue (the purchase used it) | TOR 23.2, CL-075 |
| Costing change | Approval, and only with no stock | TOR 23.14 |

## 4. Migrations

`V4_1__inventory.sql`, which includes the org-structure read grants above. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **Three-way match:** PO, IAR and supplier invoice into a voucher that clears the goods-received suspense and moves the budget from actual to disbursed; exception report (TOR 13.2–13.4, 22.4.9).
2. **Inventory, rest:** transfers between warehouses, adjustments, physical count (RPCI) with barcodes, returns and discounts.
3. **PPE and semi-expendable property** (TOR 22): property cards, PAR/ICS, depreciation, disposal.
