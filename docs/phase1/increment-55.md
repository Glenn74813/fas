# Increment 55: COA cash, check and liquidation forms

Medium-priority gaps of the [COA references review](references-compliance/README.md), items 14–16 and 23. The
templates are samples in the GAM Vol. II layouts (`docs/samples/coa-templates`); PCSO approves its own.

## 1. Changes

**New documents**

| Document | GAM Vol. II | Where it prints |
|---|---|---|
| Report of Checks Issued | App. 35 | **Checks › Reports**, per bank account and period |
| Report of Accountability for Accountable Forms | App. 67 | **Checks › Reports**: per check booklet, the numbers at the start, received, issued and left |
| Report of Collections and Deposits | App. 26 | **Cash management › Deposits and register** |
| Liquidation Report | App. 44 | **Employee receivables**, each liquidation |
| Petty Cash Voucher | App. 48 | **Petty cash**, each voucher |
| Report of Paid Petty Cash Vouchers | App. 49 | **Petty cash**, per fund and period |

**Filled fields**

- **Disbursement Voucher:**
  - Mode of Payment (check or cash);
  - Box E: check number, payment date, bank account and JEV number.

  ORS/BURS No. and MFO/PAP stay blank until PCSO decides on its obligation document.
- **RPCPPE:** the type of PPE (the classes counted), and the accountable officer, designation and date of assumption, given when printing.
- **RegSPI:** the estimated useful life of each item.
- **RPCSP:** labelled Annex A.8 of COA Circular 2022-004.

## 2. Migration

None.

## 3. Tests

- **`DemoDataIT`** prints all 55 documents from the demo data with no placeholder left.
- **`SampleTemplatesTest`** checks the 59 samples.
