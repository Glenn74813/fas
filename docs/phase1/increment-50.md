# Increment 50: BIR registration of the system (RMC 5-2021 Annex B)

**Date:** 2026-11-10 · **Scope:** what the system needs so that PCSO can register it with the BIR as a computerized
accounting system through ORUS. The checklist is RMC No. 5-2021 Annex B, read from the BIR's PDF. The line-by-line
answer is [bir-annex-b.md](../technical/bir-annex-b.md).

**Status:** built and tested (§3).

## 1. What was built

| Annex B | Delivered |
|---|---|
| 1, 2 Invoices | Document type `BIR_INVOICE` (`billing.internal.BillingDocuments`) prints an e-invoice or e-receipt with seller and buyer, items, VATable, exempt and zero-rated sales, VAT, and the Acknowledgment Certificate footer. **Print (BIR format)** on Billing › E-invoices / e-receipts. Reprints are marked. |
| 3 Books | `BOOK_GENERAL_JOURNAL` and `BOOK_GENERAL_LEDGER` (`accounting.internal.BookDocuments`), `BOOK_SALES_JOURNAL` (billing: bills less approved credit notes), `BOOK_PURCHASE_JOURNAL` (`accountspayable.internal.PurchaseBookDocuments`: supplier invoices approved for payment, input VAT at the approved `ap.input-vat-rate`), `BOOK_INVENTORY` (`InventoryDocuments`). |
| 4 Header | `documents.internal.BirHeader`: the taxpayer's name, address and TIN from the `bir.*` settings (read through the new `documents.PrintSettings`, implemented by `systemconfiguration`), the software name and the build version. `build-info` was added to the Maven build so the version is known. Every template's footer and every book's header shows them, with who printed and when. |
| 5 CSV | `POST /api/v1/documents/export` returns any printable document's main list as CSV after the BIR header; **Save as CSV** in every print dialog; audited as `DOCUMENT_EXPORTED`. |
| 8 Audit trail | `AUDIT_TRAIL` (`documents.internal.AuditTrailDocuments`, up to 5,000 events per print), on the Audit log page and in the books menu. |
| 9 Withholding certificates | Tax table entries can have `section: FINAL`. `Bir2307Service` routes them to a new list; BIR Form 2307 leaves them out. Document type `BIR_2306` prints them. Payables › BIR 2307 has a **Form** choice. Both forms are exact, clear copies of the BIR's current edition, January 2018 (ENCS), rendered from the BIR's own PDFs (`docs/bir-forms`, downloaded from bir-cdn.bir.gov.ph) at 200 dpi. The certificate's data is printed over the form's boxes: the period as MM/DD/YYYY and the TIN groups, branch codes and ZIP codes one digit per box; names, addresses, each line and the totals in Part III; and the payor's signatory (name, title and TIN) on the signature line. The 2306's 5A ICR No. box is left for aliens' ICR numbers. `docs/phase0/tools/bir_forms.py` regenerates both templates. |
| 11.b One session per user | `identity.internal.SessionLimiter` ends a user's other sessions at sign-in (and at the demo sign-in); each is audited as `OTHER_SESSIONS_ENDED`. |
| 11.s Database change logging | `backend/deploy/sql/database-audit.sql`: SQL Server Audit of every INSERT, UPDATE and DELETE, schema and security changes and SQL Server sign-ins, to files outside the database. |
| 12 Sales adjustments | `billing.internal.AdjustmentNoteService` and `bill.adjustment_note`: credit and debit notes on finalized bills, approved under `BILL_NOTE` (`bill:note:approve`), numbered on approval in `BILL_CREDIT_NOTE` or `BILL_DEBIT_NOTE`. A credit note settles part of the bill and posts Dr revenue and output tax, Cr receivable. A debit note issues a new bill linked to the original. Printed as `BILL_ADJUSTMENT_NOTE`. Billing › **Credit and debit notes** tab. |

**Demo data** (`localportal.BirDemo`):
- synthetic `bir.*` values and an AC number, and `ap.input-vat-rate` 0.12;
- the note series, with an approved credit note, an approved debit note and a credit note waiting for approval;
- a lessor paid with a 20% (demo) final tax, so Form 2306 has a payee.

**Not built, for PCSO:**
- Annex B 6 (sending sales data to the BIR) waits on the BIR's EIS specifications.
- 10.b (posting date equal to entry date): the FAS keeps both dates. PCSO to confirm with its RDO.
- 11.c, d, f (lock-out, password age and complexity) are Entra ID policies.
- 11.j–o and q (server room, network) are PCSO's.
- The filing documents are PCSO's: sworn statement, Form 2303, terminal list, SPA.

## 2. Migrations

**V7_3__bir_cas.sql** adds:
- the settings `bir.taxpayer-name`, `bir.registered-address`, `bir.tin`, `bir.acknowledgment-certificate`, `bir.acknowledgment-date`, `bir.invoice-series` and `ap.input-vat-rate`, with no values;
- the table `bill.adjustment_note`;
- the permission `bill:note:approve`, granted to the Billing Supervisor;
- the workflow `BILL_NOTE`, with one approval step.

## 3. Test evidence

| Suite | Result |
|---|---|
| `BillingDocumentsTest`, `PurchaseBookDocumentsTest`, `BookDocumentsTest`, `AuditTrailDocumentsTest` (also the CSV column finder), `SampleTemplatesTest` (53 samples), `Bir2307Test`, `SecurityWebTest` | pass |
| `DemoDataIT`: all 49 printable documents print from the demo data. Checked: <ul><li>the books and audit trail show the taxpayer, TIN and software;</li><li>the invoice shows the AC and "valid for five (5) years";</li><li>the note shows "not valid for claim of input tax";</li><li>Form 2306 has the lessor's 4,000.00 final tax, which Form 2307 leaves out;</li><li>Form 2307 has the seal;</li><li>the Sales Journal lists the credit note;</li><li>the General Journal CSV has the BIR header and the book's columns.</li></ul> | pass |
| `DatabaseAuditIT`: after `database-audit.sql` (run twice), an UPDATE made directly in the database appears in the SQL Server audit file | pass |
| `ModularityTest`: `documents` reads settings through `PrintSettings`, so there is no module cycle | pass |
| `SessionLimiterIT`: a new session ends the user's earlier one, keeps others' sessions, and is audited. It was added after the browser tests found that the limiter wrote its audit entry outside a transaction (a 500 at the second sign-in of a user); the limiter is now transactional | pass |
| Backend full `verify`: 187 unit and 235 integration tests | pass, BUILD SUCCESS |
| Browser tests (Playwright, 44) against :8181 restarted on this build, after "Local portal ready". Three specs were adjusted: the demo credit and debit notes avoid the lessee's bill the penalty test checks; the General Journal test picks its own **From** field (the books picker adds one); the JEV test allows the PCSO name to appear also in the BIR footer | 44 pass |
| Frontend typecheck | pass |
| Visual check: Forms 2307 and 2306 (January 2018 ENCS) printed by the system from the demo data | the BIR's form intact and sharp; every value in its box |
