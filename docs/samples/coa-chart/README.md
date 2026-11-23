# COA chart of accounts for government corporations (2019)

`chart-of-accounts-2019.csv` is the chart in `docs/chart.pdf`, transcribed into the layout of the **Chart of accounts**
import (Administration › Imports, type ACCOUNTS). The PDF is COA Circular 2020-002, Annex A: the conversion of accounts
from the Revised Chart of Accounts for Government Corporations (COA Circular 2015-010) to the updated chart of 2019.
The file follows the updated (right-hand) column; rows the annex marks "Deleted Account" are left out, and accounts it
moved take their new codes.

| | |
|---|---|
| Accounts | 1,332: 5 classes, 3-digit groups, 5-digit sub-groups and 1,140 eight-digit accounts that take entries |
| Type | From the first digit: 1 ASSET, 2 LIABILITY, 3 EQUITY, 4 INCOME, 5 EXPENSE |
| Parents | 8-digit → its 5-digit sub-group → 3-digit group → 1-digit class; rows are sorted so parents come first |
| Control accounts | 20101010 Accounts Payable (SUPPLIER) and 10301260 Receivable-Collecting Banks/Agents (AGENT) |
| Effective from | 2020-01-01; change it to the date PCSO adopts the chart before importing |
| Contra | Y for the 326 accounts whose normal balance is the opposite of their type: accumulated depreciation, amortization and impairment, allowances for impairment, discounts on receivables and payables, sales returns and discounts |
| Code structure | Lengths 1, 3, 5 and 8, with the type from the first digit; approve the setting `acct.code-structure` (`{"lengths": [1, 3, 5, 8], "typeByFirstDigit": {"1": "ASSET", "2": "LIABILITY", "3": "EQUITY", "4": "INCOME", "5": "EXPENSE"}}`) to check new accounts against it |

The transcription was made by reading the scanned annex (it has no text layer). Before the production load, Accounting
should check it against the signed circular, add PCSO's own sub-accounts if any, and decide which other accounts are
control accounts (receivables or payables kept by customer, employee or agent). The import validates every row and
waits for approval like any other upload; nothing in the migrations loads a chart.

The demo portal (`backend/src/test/java/localportal/DemoData.java`) loads the same file from
`backend/src/test/resources/localportal/chart-of-accounts-2019.csv`, so the demo shows the real chart. Keep the two
copies the same.
