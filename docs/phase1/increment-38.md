# Increment 38: inventory aging, approval dates and an accessibility sweep

**Date:** 2026-10-27 · **Scope:** the start of item 8 of the gap list in increment 29 §5: the inventory aging report (MP 11.2-11), document, approval and posting dates kept apart on screen (MP 21-07), an automated accessibility check (MP 21-09), and plain amounts in property messages.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-103. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Inventory aging | **Inventory › Analysis › Inventory aging.** The stock on hand at a date, per item, warehouse and fund:<br>• **Age buckets:** the user types the limits (default 30, 90, 180 and 365 days). Each bucket shows its value and quantity, with totals per bucket.<br>• **How stock is aged:** stock on hand counts as the newest arrivals into the warehouse (first in, first out), whatever the item's costing method. Its value is shared out by quantity at the item's balance cost. Stock transferred in is aged from its transfer.<br>• **Non-moving stock:** the last issue date is shown, and an item not issued within a chosen number of days (default 180) is flagged. The report gives how many lines are flagged and their value, and can show the flagged lines only.<br>• Works for past dates from the stock ledger. | MP 11.2-11 |
| Dates on screen | Journal details show the posting date, document date, who prepared it and when, and who approved it and when. Voucher details show the voucher date and when it was prepared, approved and paid. Times are in Manila time. | MP 21-07 |
| Accessibility sweep | A new E2E test signs in as twelve roles and opens every page in their menus and every tab on those pages. On each it checks the browser's accessibility tree for fields, lists, buttons, links and tabs with no accessible name, images without alt text, and the page language. Everything passed on the first run. A manual audit (keyboard use, contrast, screen reader) is still needed. | MP 21-09 |
| Property messages | Amounts in property messages and history remarks (carrying amount, residual value, recoverable amount, capitalisation threshold, opening depreciation) now read like "1,234.50" instead of "1234.5000". | — |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 165 | pass |
| of which new: **InventoryAgingTest**: stock on hand is the newest arrivals, with any rest older than all of them; buckets follow the limits; bad limits refused. | 2 | pass |
| SQL Server ITs from increments 1–37 | 203 | pass |
| **InventoryAgingIT** (new), on a synthetic stock card in 2230–2231: an item received twice and partly issued splits 10 + 5 across the newest and oldest buckets (₱200.00 and ₱100.00); an item never issued for 200 days is non-moving; bucket totals, the non-moving count and value, and an earlier date. | 1 | pass |
| **Total** | **369** | **pass** |

Frontend: typecheck and 73 tests pass (new: the aging query, Manila date and time). The API contract covers 423 spec paths.

E2E: 37 tests, all passing. New: the accessibility sweep; the inventory analysis test now also opens the aging view and changes its limits.

## 3. Migrations

None.

## 4. Next

The rest of item 8: framework agreements, the IAR layout and print log, exports, asset images, property alerts and downloads, role dashboards, and API keys (TOR 27.3.3).
