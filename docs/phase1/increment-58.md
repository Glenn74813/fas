# Increment 58: the remaining gaps of the COA references review

Items 12, 18, 21, 22 and 23 of the [COA references review](references-compliance/README.md).

## 1. Changes

**Accounting not supported before (item 12)**
- **Intangible assets.** A property class can be of kind `INTANGIBLE` (computer software, licences), amortized monthly like PPE with the accounts the posting rules give the class, and issued on a PAR.
- **Leases where PCSO is the lessee (PFRS 16).** **Right-of-use (PFRS 16)** on the lease register measures the lease:
  - the liability is the present value of the rentals at the rate PCSO sets;
  - the right-of-use asset is the liability plus the initial direct costs;
  - on approval (`FA_LEASE`) recognition is posted;
  - a daily job then posts each month-end's interest and depreciation (`LEASE/...` rules).
- **Investments register** (**Cash management › Investments**):
  - time deposits, treasury bills and bonds are placed from a bank account and approved by the treasurer (`CASH_INVESTMENT`);
  - interest is accrued at each month-end;
  - the proceeds are recorded at maturity (`INVESTMENT/...` rules).
- **Prior-period errors (PPSAS 3).** A journal can be tagged as correcting a prior-period error, naming the year it restates. The statements then put its effect in the opening balances and restate the comparative year's balances.

**Audit data (item 18):** the budget movements dataset (`BUDGET_MOVEMENTS`), through the new published view `acct.v_account`.

**Due-date alerts (item 21)**, which users subscribe to under **My alerts**:
- collections not deposited by the next banking day;
- the Report of Checks Issued due by the 5th;
- the semi-expendable count report due on 31 July and 31 January;
- relief from accountability due within 30 days of a loss report;
- investments maturing.

**Missing flows (item 22)**
- **Lost or stale checks.** A lost check is taken off the bank balance after approval, like a stale one. A replacement check then pays the same payee for the same voucher.
- **Officer clearance** (`OFFICER_CLEARANCE`, on each employee). Every module lists what the officer still answers for, through `shared.reporting.ClearanceCheck`: cash advances, property, losses, petty cash, undeposited collections.
- **User access review** (`ACCESS_REVIEW`). The roles in force are flagged when the holder has not signed in, is disabled, or the grant has ended. It reads the published view `iam.v_role_grant`.
- **Customer confirmation letter** (`CUSTOMER_CONFIRMATION`, on each customer).
- **COA audit adjustments.** A journal can be tagged with the audit observation memorandum that asked for it.
- **Schedule of taxes withheld due to the BIR** (`TAXES_WITHHELD_SCHEDULE`), with the due day PCSO sets (`ap.withholding-remittance-day`).

**Wording (item 23):** example account codes in previews now use the 8-digit codes of the GOCC chart.

## 2. Migration

**V8_0**:
- the views `acct.v_account` and `iam.v_role_grant`;
- the `INTANGIBLE` class kind;
- `acct.journal_tag` and the permission `acct:journal:tag`;
- `fa.lease_measurement` and `fa.lease_posting`;
- `cash.investment`;
- the workflows `FA_LEASE` and `CASH_INVESTMENT`;
- `chk.check_replacement`, with the voucher's one-live-check index now excluding stale checks;
- the setting `ap.withholding-remittance-day`.

## 3. Tests

- **`RemainingGapsIT`**, on the demo data, covers:
  - intangibles and the roll-forward;
  - the lease measured and posted;
  - an investment accrued and matured;
  - a prior-period correction;
  - a lost check replaced;
  - the new documents;
  - the alerts.
- **`LeaseAccountingTest`** checks the present value and the schedule.

## 4. Still open

- **Item 10:** closing through the Revenue and Expense Summary.
- **Item 17:** whether a budget-versus-actual statement is needed for PCSO.
- **Item 20:** the GAM cash journals as books.

These wait on PCSO and COA; see the questions in the compliance review.
