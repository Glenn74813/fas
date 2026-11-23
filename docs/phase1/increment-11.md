# Phase 4 · Increment 11: Three-way match into vouchers

**Date:** 2026-10-23 · **Scope:** supplier invoices entered against purchase orders, the automatic three-way match with the PO and the accepted deliveries (IAR), the exception report, the Department Manager's approval of the AP clearing entry, and the voucher prepared from the matched invoice (TOR 13.2–13.4, 13.12, 22.4.9).
**Status:** built and tested on SQL Server 2025 (§2). This closes the gap left by Increment 10: vouchers for PO deliveries now come from the match, clear the goods-received suspense, and do not charge the budget a second time. Not yet built:
- Late-delivery penalties (TOR 13.13) and purchase returns and discounts (TOR 22.4.8), which reduce what the voucher pays.
- Approving an exception as is (e.g. with a credit memo to follow); today the invoice must be corrected until it matches (CL-076).
- Requests for payment with scanned attachments (TOR 13.1) and barcode scanning.

Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Retrieving the PO | The AP clerk sees the POs with accepted deliveries still to invoice and picks one. Every PO line shows what was ordered, accepted and already invoiced, and the PO price. The invoice starts pre-filled with what is open, at the PO price. New published `ReceiptApi` (inventory) serves the accepted IAR lines. | TOR 13.2 · MP-7.2-04 |
| Supplier invoice | The supplier's invoice number, invoice date, date PCSO received it, the total the supplier states, and per PO line the quantity and unit price invoiced. **The same invoice of the same supplier cannot be entered twice**; a rejected or cancelled one frees the number. | TOR 13.3, 13.12 |
| Three-way match | Runs on every save, and again on submission under a per-PO lock, so two invoices can never take the same delivery. Each line is checked:<br>• **quantity** against the accepted IAR quantities on that PO line not yet invoiced, taken oldest first; a delivery taken in full gives up exactly its remaining value, so partial invoicing leaves no centavo behind;<br>• **price** against the PO price;<br>• **stated total** against the lines.<br>Exceptions: *not received*, *price differs from PO*, *total does not agree*, *supplier not active*. Only a matched invoice can be submitted.<br>Price and total tolerances come from the approved `ap.match-tolerances` setting (CL-018). It is **not seeded**: without it, prices and totals must agree exactly. A quantity above what was accepted is never tolerated. | TOR 13.3, 22.4.9 · MP-7.2-05 |
| AP clearing entry | A matched invoice goes to the **Department Manager** (`AP_MATCH`, new role AP_DEPARTMENT_MANAGER, which the AP clerk cannot also hold). Approval posts:<br>• **Dr goods received not invoiced** (`IAR/SUSPENSE`) for the value of the deliveries matched, in the office each was received in;<br>• **Cr AP clearing** (`AP_MATCH/CLEARING`), kept by supplier, for the amount payable;<br>• a tolerated price difference to `AP_MATCH/PRICE_VARIANCE`, added to or released from the PO line's budget at actual.<br>Rejection frees the invoice number and its deliveries. | TOR 13.3 · MP-7.2-06, 7.2-07 |
| Voucher from the invoice | From an approved match, the clerk prepares and submits the voucher in one step. The invoice is its billing, and it has one line per invoiced PO line debiting AP clearing. Taxes are withheld as on any voucher, and approval follows the existing `AP_DV` signing workflow.<br>**Its lines are not charged to the budget again**: the preview shows "charged when the goods were accepted". Paying it moves the PO line's budget from actual to disbursed.<br>A matched voucher cannot be edited. Cancelling it reverses its entry but leaves the budget at actual (the goods were received), and the invoice can be vouchered again. | TOR 13.4, 13.9, 13.10 · MP-7.2-08, 7.2-09 |
| Reports | **Match exceptions** (TOR 13.3, 22.4.9): invoices that do not match, with their exceptions and age; and deliveries received but not invoiced, with their age and value. **Billing age** (TOR 13.12): supplier billings not yet paid, by days since PCSO received them. | TOR 13.3, 13.12, 22.4.9 |
| UI | **Accounts payable** gains the tabs *Supplier invoices* (pick a PO, enter the invoice, see the match line by line with the deliveries taken, exceptions, submit, prepare the voucher), *Match exceptions* and *Billing age*. A voucher that pays a matched invoice links back to it. Approvals label and link `AP_MATCH`. | MP §21 |
| Demo portal | New user **Dina** (Department Manager); demo AP clearing (2-07) and price-variance (5-06) accounts and rules. | — |

**Not seeded (PCSO must approve before use):** `ap.match-tolerances`, the `AP_MATCH/CLEARING` and `AP_MATCH/PRICE_VARIANCE` posting rules, and who the Department Manager is (one approval step for now).

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: MatchRulesTest 6) | 126 | pass |
| SQL Server ITs from increments 1–10 | 107 | pass |
| **ThreeWayMatchIT** (new), match to payment:<br>• A PO of 100 pens and a repair service; deliveries of 60 pens plus the service, then 40 pens: suspense −1,500, budget actual 1,500.<br>• Invoice A for 70 pens and the service is matched across both deliveries (60 + 10) and approved: suspense −300, clearing −1,200, budget unchanged. A duplicate invoice number is refused. The exception report shows 30 pens (300.00) received and not invoiced.<br>• Invoice B for 31 pens is an exception and cannot be submitted; corrected to 30 it is approved, and suspense is 0.<br>• A's voucher previews as charged at receipt and cannot be edited. Once approved: clearing −300, AP control −1,200, budget actual still 1,500. On payment, actual is 300 and disbursed 1,200, and the invoice is paid.<br>• B's voucher is approved, then cancelled: the invoice is open for a voucher again, clearing is back to −300, the budget is still actual 300, and a new voucher can be prepared. | 1 | pass |
| **ThreeWayMatchIT** (new), price variance: 210 against a PO price of 200 is beyond the synthetic tolerance; a total that disagrees is an exception; 200.50 is within it. Approval posts variance 5.00 and budget actual 2,005; payment disburses 2,005. | 1 | pass |
| **ThreeWayMatchIT** (new), rejection: a second invoice for the same deliveries does not match while the first is pending; the preparer cannot approve; rejection frees the deliveries and the invoice number. | 1 | pass |
| **ThreeWayMatchIT** (new), the setting key and the workflow are registered. | 1 | pass |
| **Total** | **237** | **pass** |

Frontend: typecheck and 33 tests pass (new: the invoice pre-fill, the lines total in centavos, the exception labels).

**Checked in the portal:**
1. Sol received the demo PO in full (DR-88001, ₱6,880) and Ike accepted it.
2. Olga entered **SI-5521** at ₱115 a box against the PO price of ₱112. It showed *price differs from PO*, with submission disabled. Corrected to ₱112 and ₱6,880, it matched and was submitted.
3. **Dina** approved it from Approvals.
4. Olga prepared **DV-OPERATING-2026-00001** from it. The voucher shows the invoice as its billing, two lines to AP clearing, and the note that the budget is not charged again. Carla approved it.
5. Trial balance: inventory 6,880; goods received not invoiced 0; AP clearing 0; AP trade −6,880. Budget (HO, 5-01): actual 6,880, charged once.
6. Billing age lists SI-5521 as vouchered.

**Found while checking:** the voucher date and particulars fields overflowed the invoice dialog sideways; they now wrap.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Tolerances | None unless approved; prices and totals then must agree exactly, and quantities are never tolerated | CL-018, CL-076 |
| Which deliveries an invoice takes | Oldest first, per PO line | CL-076 |
| Price variance | Own account; budget actual adjusted on the PO line's budget line | G §6, CL-076 |
| Clearing entry date | Posted on the approval date, with the invoice date as its document date | CL-076 |
| Exceptions | Must be corrected; no approve-as-is | CL-076 |
| Paying matched invoices | Only through the voucher prepared from the match | TOR 13.4 |

## 4. Migrations

`V4_2__three_way_match.sql`:
- tables `ap.supplier_invoice`, `supplier_invoice_line`, `invoice_receipt`, `match_exception`;
- `invoice_id` on `ap.disbursement_voucher` and `pre_charged` on `ap.dv_line`;
- permissions, the AP_DEPARTMENT_MANAGER role with its SOD rule, the `AP_MATCH` workflow, and the `ap.match-tolerances` key.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **Inventory, rest:** transfers between warehouses, adjustments, physical count (RPCI) with barcodes, purchase returns and discounts (TOR 22.4.8, 23.20).
2. **Late-delivery penalties** (TOR 13.13–13.14) deducted on the matched voucher.
3. **PPE and semi-expendable property** (TOR 22): property cards, PAR/ICS, depreciation, disposal.
4. **Billing and e-invoice** (TOR 26).
