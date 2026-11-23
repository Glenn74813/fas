# Increment 41: standard item codes across procurement, stock and property

**Date:** 2026-10-27 · **Scope:** standard coding of items across systems and modules (TOR 22.3.2).

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-105. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| One catalogue | The **inventory item master** is now the one list of item codes for the whole system.<br>• **Stocked or not:** an item is either kept in stock, or catalogued only. Catalogued-only items cover property (laptops, chairs …), non-stock supplies and services. They have a code and a unit but never appear on a stock card, a reorder list or a reorder alert.<br>• **Standard code:** an item may also carry an outside standard code PCSO adopts, such as a government product code. No scheme is assumed, and each standard code is used once.<br>• **Rule:** an item that holds stock cannot be made catalogued-only. | TOR 22.3.2 |
| Purchase requests | A request line may still be uncatalogued, with the item code left blank. If it names an item code, the code must be an active item of the master, requested in that item's unit of measure; otherwise the line is refused with the reason.<br>• **Form:** typing a code and leaving the field fills in the unit, and the item's name when no description was typed.<br>• **Lookup:** procurement looks codes up through a new published interface (`procurement.ItemCatalog`) that inventory provides. Procurement therefore never reads inventory's tables, and the modules keep their one-way dependency. | TOR 22.3.2 |
| One code end to end | The code runs from the request through the purchase order and the inspection and acceptance report:<br>• **Stocked items:** to the stock card.<br>• **Property:** to the property register. A registered asset keeps the item code of the line it was bought on, shown on the property card and available in the property report dataset. | TOR 22.3.2 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 167 | pass |
| SQL Server ITs from increments 1–40, updated where they used a placeholder unit for catalogued items | 213 | pass |
| **ProcurementIT**, new test: the catalogue lookup; an unknown code and a wrong unit are refused; a code typed in lower case is kept as the standard code. | 1 | pass |
| **FixedAssetsIT**, new test: a catalogued, non-stocked laptop is requested, ordered and accepted without entering stock; it is registered as property carrying its item code, with the PPE ledger charged once. | 1 | pass |
| **Total** | **382** | **pass** |

Frontend: typecheck and 81 tests pass (new: filling a request line from the item master). The API contract covers 434 spec paths.

E2E: 40 tests, all passing (§4).

## 3. Migrations

`V6_9__standard_item_codes.sql`:
- adds `inv.item.stocked` (1 for every existing item) and `inv.item.standard_code`, unique when given;
- adds `fa.asset.item_code`.

## 4. E2E

40 tests, all passing, on demo data whose purchase requests now name item master codes. The demo's item master is loaded before its first purchase request; the first run showed it was loaded after.

## 5. Next

Other TOR software items still open:
- framework agreements (MP 12.2-05, pending CL-020);
- OAuth 2.0 client credentials for system clients;
- backup, recovery and retention tooling (MP 19);
- load and failover tests (MP 20);
- the IAR in its prescribed layout with a print log;
- dashboards per role.
