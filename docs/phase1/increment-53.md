# Increment 53: chart of accounts, petty cash and depreciation rules

Medium-priority gaps of the [COA references review](references-compliance/README.md), items 7, 11 and 13. Values the
references leave to the agency are PCSO settings; none is seeded.

## 1. Changes

**Chart of accounts** (GAM Vol. III; COA Circular 2020-002)

- **Contra accounts.** An account can be a *contra* account (accumulated depreciation, allowances for impairment, sales discounts). Its normal balance is the opposite of its type's. The chart shows the normal balance, and the trial balance marks an **Abnormal** balance (on the wrong side). The chart import has an optional `contra` column. The sample GOCC chart marks its 326 contra accounts.
- **Code structure.** The setting `acct.code-structure` gives the allowed code lengths and the type each first digit stands for (e.g. 1, 3, 5, 8; 1 ASSET … 5 EXPENSE). New accounts must fit it, and a child's code must start with its parent's.
- **Chart changes import.** The import **Chart of accounts changes** (`ACCOUNT_CHANGES`, approved like the chart upload) renames, re-parents, sets postable, or deactivates existing accounts in bulk.
- **Statement layouts.** A layout that maps an unknown account, or counts an account twice on one basis (on two lines, or under a parent mapped elsewhere), is refused.
- **Funds.** New funds are requested (with their authority) and approved by another person (`ORG_FUND`) under **Organization structure › Funds**, instead of by migration.

**Petty cash** (GAM Vol. I ch. 6)

- The setting `cash.petty-cash-rules` sets the most one voucher may pay, a window within which vouchers to the same payee for the same account count together (no splitting), and accounts petty cash may not be charged to.

**Depreciation and impairment** (GAM Vol. I ch. 10)

- **Start rule.** The depreciation policy can be `MID_MONTH`: from the month of acquisition when acquired on or before the 15th, otherwise from the next month.
- **Non-depreciable classes.** A PPE class can be **not depreciated** (land, construction in progress).
- **Change in estimate.** **Revise estimate** proposes a new total useful life and residual value. After approval (`FA_ADJUSTMENT`), the carrying amount less the new residual value is spread over the months left.
- **Impairment reversal.** An impairment with a recoverable amount above the carrying amount reverses earlier losses, up to what they were (`FA/IMPAIRMENT_REVERSAL`).
- **Semi-expendable impairment.** Semi-expendables still in storage can be impaired.

## 2. Migration

**V7_6**:
- `acct.account.contra`;
- settings `acct.code-structure` and `cash.petty-cash-rules`;
- `org.fund_request`, the `ORG_FUND` and `IMPORT_ACCOUNT_CHANGES` workflows, and permissions `org:fund:request` and `org:fund:approve`;
- `fa.asset_class.depreciable` and `fa.asset.estimate_revised`;
- `ESTIMATE` adjustments.

## 3. Tests

- **`ChartAndAssetRulesIT`**, on the demo data, covers:
  - contra accounts are credit-normal;
  - the code structure is enforced;
  - layouts cannot count an account twice;
  - a fund is added on approval;
  - petty cash limit, splitting and excluded accounts;
  - land is not depreciated;
  - impairment and its capped reversal;
  - a change in estimate.
- **`DepreciationTest`** covers the mid-month start.

The demo approves the code structure and petty cash limits, a land class with a lot, and a pending Printing Cost Fund.
