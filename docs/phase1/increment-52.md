# Increment 52: the high-priority gaps of the COA references review

Closes the six high-priority gaps of the review in [references-compliance](references-compliance/README.md). Values
the references leave to the agency are PCSO settings, and none of them is seeded. Accounts come from posting rules PCSO
approves.

## 1. Changes

| # | Reference | What the system does now |
|---|---|---|
| 1 | PD 1445 s.89, s.101; GAM Vol. I ch. 6 | A further **cash advance is refused** while the employee has one unpaid or unliquidated. Accountable officers' **fidelity bonds** are kept per employee (number, issuer, amount, period, cancellation). The setting `ar.advance-bond-required` (true/false) makes an advance need a bond in force on its date for at least its amount. A **Fidelity bonds ending** alert is available. |
| 2 | COA Circular 2022-004 §4.8–4.14 | See the semi-expendable rules below. |
| 3 | PD 1445 s.73; C2022-004 §4.17–4.19; GAM Vol. I ch. 10 §41 | See the loss and relief flow below. |
| 4 | Annual audit; 2009 RRPC | New module **COA audit findings** (`coaaudit`, screen **Accounting › COA audit findings**). It holds the status of implementation of audit recommendations (AAPSI): fully, partially, not implemented or no longer applicable, with the action taken and the reason. It also holds notices of suspension, disallowance and charge: the answer or appeal date proposed as 90 days or 6 months from receipt, partial settlements, appeal and lifting. Two alerts: **COA recommendations due** and **COA notices to answer**. |
| 5 | PD 1445 s.4(6); COA Circular 2012-001 | See the supporting documents below. |
| 6 | GAM Vol. I ch. 5 §32–36 | See the dishonored checks and cash counts below. |

### Semi-expendable property (gap 2)

- **Useful life.** A semi-expendable class needs an estimated useful life.
- **Low and high value.** Once PCSO approves `fa.semi-expendable-low-value-limit` (₱5,000 under the circular), each ICS is **low- or high-valued**, and the two cannot be mixed. The ICS number allocation carries a `VALUE_CLASS` dimension (SPLV/SPHV), so PCSO can give the ICS series separate low- and high-valued sequences.
- **Re-issue rule.** A low-valued item of the same class is not issued to an employee who still holds one within its life, unless a reason is given.
- **End of life.** A daily run ends the accountability for low-valued items whose useful life has run out since their first issue: the ICS line is cancelled, the item becomes **Life ended**, and the property card records it. No entry is posted, since the item was expensed on issue.

### Lost property and relief (gap 3)

**Supply and property › Lost property and relief** records the RLSDDP/RLSDDSP and the item's status.

- **Charge.** The answerable officer is charged Dr `FA/DUE_FROM_OFFICERS` / Cr `FA/OTHER_DEFERRED_CREDITS`:
  - for an item in an end-user's custody, at once, at its current replacement cost;
  - for an item in storage, at its carrying amount, but only when no request for relief is filed within 30 days. A daily run posts this.
- **Relief.** Relief requested and COA's decision are recorded. Relief granted reverses the charge, and relief denied charges the officer if not yet charged.
- **Derecognition** remains the disposal.

### Supporting documents (gap 5)

- **Where they are filed.** Supporting documents can be filed with journals, disbursement vouchers, supplier invoices, official receipts and liquidations. They are validated and scanned like every attachment, cannot be removed, and each module decides who may see and add them.
- **Checklist.** Once PCSO approves `ap.claim-types` (each kind of claim with its required documents), a voucher must name its kind of claim and carry every listed document before it is submitted or approved. A voucher made by the system (from an invoice, request or cash advance) is checked at approval, and the clerk sets its kind of claim and attaches the documents while it waits.

### Dishonored checks and cash counts (gap 6)

**Treasury › Dishonored checks and cash counts** covers both.

- **Dishonored checks.**
  - **Recording.** A deposited check the bank returns is recorded on a numbered **Notice of Dishonored Checks** (series `DISHONORED_CHECK`). Its receipt becomes **Dishonored**, and Dr `COLLECTION/DISHONORED_CHECK` (Other Receivables) / Cr the bank account is posted.
  - **Redemption.** The check is redeemed by a new official receipt whose nature PCSO maps to the same receivable.
- **Cash counts.**
  - **Shortage.** A collecting officer's shortage posts Dr `COLLECTION/OFFICER_SHORTAGE` / Cr `COLLECTION/UNDEPOSITED` and is restituted on an official receipt.
  - **Overage.** An overage posts Dr `COLLECTION/UNDEPOSITED` / Cr `COLLECTION/OVERAGE`.
  - **Separation of duties.** The officer counted cannot record their own result.

### Demo data

`ComplianceDemo` adds:
- bonds for six employees, one of them ending within the month;
- ten recommendations of last year in every status, and four notices: lifted, part-settled, open and appealed;
- four loss reports at each stage of relief;
- two dishonored checks, one redeemed;
- a cashier's shortage (restituted) and overage.

The demo sets the low-valued limit to ₱5,000 after the property data is loaded. It also adds demo posting rules for the new roles (GOCC chart: 10399020, 20501990, 10399990, 40699990) and two collection natures, for redeemed checks and restituted shortages. `ap.claim-types` is not set in the demo, so vouchers flow as before until PCSO lists its claims.

## 2. Migration

**V7_5__coa_compliance.sql** adds:
- `ar.fidelity_bond`;
- `fa.loss_report`;
- the `coa` schema (`audit_recommendation`, `audit_notice`);
- `doc.supporting_document`;
- `cash.dishonored_check` and `cash.cash_variance`;
- the ICS value-class columns, the `LIFE_ENDED` asset status, the new asset event types, the `DISHONORED` receipt status and `ap.disbursement_voucher.claim_type`;
- four setting keys (none valued);
- five permissions and their role grants.

## 3. Test evidence

| Suite | Result |
|---|---|
| `CoaComplianceIT` (on the demo data): losses charged and relieved as the circular says, with the right accounts; low- and high-valued ICSs kept apart; re-issue refused without a reason; life ended after 60 months; dishonored checks and variances with their journals; COA findings summary; a voucher refused at approval until its kind of claim and documents are filed | pass |
| `CollectionsAndEmployeesIT`: a second advance refused while one is unliquidated; a bond recorded and listed | pass |
| `DemoDataIT` (every area has its records, incl. the new tables), `InventoryDataCheckIT` | pass |
| `SchemaDocsIT`, `OpenApiSpecIT`, `UmlDocsTest` (regenerated) | pass |
| Full backend `./mvnw verify`: 188 unit and 241 integration tests | pass |
| Frontend typecheck; vitest (90 tests, incl. the API contract) | pass |
| Browser on :8181, as Carla, Noel, Pat and Olga: COA findings (both tabs, settle dialog), dishonored checks and cash counts, lost property (list and report form), voucher supporting documents. Fixed on the way: the cash-count form lists collecting officers from `GET /api/v1/cash/collecting-officers` (a Treasurer cannot browse all users); the loss form reads the asset master list and the property employee list | pass |

## 4. Not done here (from the review, medium and low priority)

The remaining items stay listed in [references-compliance/README.md](references-compliance/README.md), items 7–23.
