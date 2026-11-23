# Increment 44: the COA chart of accounts in place of the demo placeholders

**Date:** 2026-10-27 · **Scope:** the COA-prescribed chart of accounts (MP 2.3-02, 5.3-01; CL-010), from `docs/chart.pdf`.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-108. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| The chart, ready to import | `docs/chart.pdf` is COA Circular 2020-002, Annex A: the Revised Chart of Accounts for Government Corporations, updated in 2019. It is a 41-page scan with no text layer, and was transcribed into `docs/samples/coa-chart/chart-of-accounts-2019.csv` in the layout of the **Chart of accounts** import (ACCOUNTS).<br>• **Content:** 1,332 accounts. These are 5 classes, 3-digit groups, 5-digit sub-groups and 1,140 eight-digit accounts that take entries. The file follows the updated column of the annex: deleted accounts are left out, and moved accounts take their new codes.<br>• **Structure:** each account's type comes from the first digit, and its parent from the code itself. Parents come before their children.<br>• **Control accounts:** 20101010 Accounts Payable (by supplier) and 10301260 Receivable-Collecting Banks/Agents (by agent).<br>• **PCSO accounts:** PCSO's own accounts are present, for example 40202300 Income from Gaming Operations, 20101120 Prizes Payable, 50214120 Charity Expenses and 10404180 Play/Bet Slips and Thermal Rolls.<br>The README in the same folder says what to check before the production load. No migration loads a chart: production loads it through Imports, with validation and approval. | MP 2.3-02, 5.3-01 |
| Demo on the real chart | The demo portal no longer makes up "1-01 test account" codes. It loads the same file, and every demo posting rule, bank account, opening balance, voucher, budget line, procurement-plan item, expense class, inter-branch setting, allocation rule and foreign-currency account now uses a fitting COA account. Examples:<br>• cash in bank: 10102020 Cash in Bank-Local Currency, Current Account;<br>• accounts payable: 20101010;<br>• goods received, not yet invoiced: 29999990 Other Payables;<br>• supplies issued: 50203010 Office Supplies Expenses;<br>• ICT equipment: 10605030, with accumulated depreciation and impairment in 10605031 and 10605032;<br>• agents' sales: 40202300 Income from Gaming Operations;<br>• due from branches and due to head office: 10304070 and 20301060.<br>The budget expense classes now follow the chart: agents' commissions (50299150) count as MOOE, and PS is 50101010 Salaries and Wages-Regular. | MP 5.3-01 |

Every account field (increment 43's searchable list) now shows the real titles, for example "50203010 Office Supplies Expenses".

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 172 | pass |
| **CoaChartFileTest**, new:<br>• every row fits the import's columns;<br>• codes are 1, 3, 5 or 8 digits and appear once;<br>• each type matches its first digit;<br>• each parent comes first and is the code's prefix;<br>• only 8-digit accounts take entries;<br>• control accounts name their subledger;<br>• 1,332 accounts, 1,140 of them for entries;<br>• the demo copy is identical to the documented file. | 2 | (included above) |
| SQL Server ITs | 225 | pass |

Integration tests keep their own synthetic accounts; they do not depend on any chart.

Frontend: the typecheck and 84 tests pass.

E2E: the full run on a fresh demo portal passed 43 of 44 tests. The failure was the budget test, which expected the old MOOE total of ₱750,000. With agents' commissions now in MOOE, the total is ₱1,350,000. The expectation was corrected, and the budget spec then passed on a fresh portal. Four specs were also changed to select real accounts: budget (40202050 Rent/Lease Income), payment requests (50203010), foreign currency (10103020) and payments (19901030).

## 3. Migrations

None.
