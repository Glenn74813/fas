# Increment 54: valuation, acquisitions and year-end items

Medium-priority gaps of the [COA references review](references-compliance/README.md), items 8, 9 and 10.

## 1. Changes

**Property acquired other than by purchase** (GAM Vol. I ch. 10). Property not received on an IAR is registered with
how it came. Each is posted when the property approver approves the registration:

- **Donated:** at fair value, Cr `FA/DONATION_SOURCE`.
- **Transferred in from another agency:** at its carrying amount, with the accumulated depreciation, Cr `FA/TRANSFER_IN_SOURCE`.
- **Construction completed:** Cr `FA/CONSTRUCTION_IN_PROGRESS`.

Opening registrations still post nothing. A transfer out to another agency remains a disposal mode PCSO configures.

**Allowance for impairment of receivables** (PFRS 9; GAM Vol. I ch. 7). **Accounts receivable › Allowance for
impairment** works like this:
- open agents' receivables of a fund are aged by days since the sales date;
- the loss rates PCSO approves (`ar.impairment-rates`) apply to each age;
- the difference between the allowance required and the allowance in the ledger is posted after approval (`AR_ALLOWANCE`).

**Inventory write-down to net realizable value** (GAM Vol. I ch. 8). **Inventory › Write-downs**:
- the net realizable value per unit is approved (`INV_WRITE_DOWN`);
- the value on hand becomes quantity × NRV;
- the layers keep their share and the stock card shows a REVALUE line;
- Dr `INVENTORY/WRITE_DOWN_LOSS` / Cr `INVENTORY/STOCK` is posted.

**Year-end adjustments** (GAM Vol. I ch. 19). **Fiscal periods › Year-end adjustments** lists, as of the year-end:
- petty cash vouchers not yet replenished (to expense);
- checks not yet released (to restore to cash, since checks are credited to cash when prepared).

The accountant books these by JEV. Closing through Revenue and Expense Summary remains a PCSO decision.

## 2. Migration

**V7_7**:
- asset sources DONATION, TRANSFER_IN and CONSTRUCTION;
- `ar.impairment_allowance` and the setting `ar.impairment-rates`;
- `inv.write_down` and the REVALUE movement type;
- the `AR_ALLOWANCE` and `INV_WRITE_DOWN` workflows;
- permissions `ar:allowance:prepare` and `ar:allowance:approve`.

## 3. Tests

- **`ValuationIT`**, on the demo data, covers:
  - each acquisition posts against its source;
  - the allowance equals what the rates require, and the ledger holds it;
  - the write-down keeps stock, layers, stock card and ledger together.
- **`InventoryDataCheckIT`** now covers revaluations and write-down journals.
