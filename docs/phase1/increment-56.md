# Increment 56: audit data extraction and subsidiary ledger reconciliation

Medium-priority gaps of the [COA references review](references-compliance/README.md), items 18 and 19.

## 1. Changes

**Data for COA's computer-assisted audit** (Financial Audit Manual)

- **Journal lines.** The ad hoc dataset of journal lines gains the line number, journal status, who prepared and approved each entry, and when it was prepared, approved and posted.
- **New datasets.** Official receipts (`COLLECTIONS`), checks (`CHECKS`), stock movements (`STOCK_MOVEMENTS`) and the audit log (`AUDIT_LOG`).
- **Export limit.** PCSO can raise the CSV export limit from 50,000 up to 1,000,000 rows (`rpt.export-row-limit`). Every export stays audited.

**Subsidiary ledgers vs GL** (**Ledgers › Subsidiary ledgers vs GL**). Each module's own records are compared with the
book balance of their accounts, per fund:
- agents' open receivables;
- unliquidated cash advances;
- approved unpaid vouchers;
- the property register (cost, accumulated depreciation and impairment);
- petty cash funds at imprest;
- stock on hand.

Postings to control accounts that name no subledger show as differences. Each module adds its records through
`shared.reporting.SubsidiaryLedger`.

## 2. Migration

**V7_8**:
- the published view `iam.v_user` (names of users, for exports);
- the setting `rpt.export-row-limit`.

## 3. Tests

**`AuditDataIT`**, on the demo data, covers:
- every subsidiary ledger is reported, and stock agrees with its ledger;
- an auditor extracts journal lines with preparer and posting time, receipts, checks, stock movements and the audit log.

## 4. Still open from the review

- **Item 12:** intangible assets, PFRS 16 leases, investments and the restatement of prior-period errors.
- **Item 17:** notes to the financial statements and the multi-column statement of changes in equity.
- **Item 20:** the GAM cash journals, which wait on PCSO's decision on its books.
- **Items 21–22:** the remaining due-date alerts and flows.
