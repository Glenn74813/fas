# BIR registration: RMC 5-2021 Annex B compliance matrix

This is the system's answer to each line of **Annex B, Standard Functional and Technical Requirements**, of RMC No.
5-2021. PCSO files Annex B with its sworn statement (Annex A-1, or A-2 jointly with the supplier) when it registers the
FAS through ORUS. Each row says how the FAS meets the line and where it can be seen.

The registration itself is PCSO's: Form 2303, the sworn statement, the list of terminals with serial numbers and
locations, and the SPA or board resolution. The supplier signs the joint statement and certifies the software. See
[the filing pack](#filing-pack) at the end.

**Settings PCSO approves before printing for the BIR.** Each is approved under Administration › Settings, proposed by one
person and approved by another; none has a built-in value:

| Setting | What it is |
|---|---|
| `bir.taxpayer-name` | Registered name, as on Form 2303 |
| `bir.registered-address` | Registered address where the books are generated |
| `bir.tin` | The TIN line, e.g. "VAT REG TIN 000-000-000-00000" |
| `bir.acknowledgment-certificate` | The Acknowledgment Certificate number, once issued |
| `bir.acknowledgment-date` | The date the AC was issued |
| `bir.invoice-series` | The invoice series range the AC covers |
| `bill.seller` | Seller details on e-invoices, with the Permit to Issue electronic invoices (`ptiNumber`, RMC 98-2026) |
| `bill.cashier-tax-codes` | Which natures of collection on cashier receipts carry VAT (the rest are VAT-exempt) |
| `ap.input-vat-rate` | VAT rate for the input VAT shown in the Purchase Journal |
| `ap.withholding-taxes` | The withholding tax table, with the section of each code (EXPANDED, BUSINESS or FINAL) |
| `ap.withholding-agent` | PCSO as withholding agent on Forms 2306 and 2307 |

## Matrix

| Annex B line | Complied | How the FAS meets it |
|---|---|---|
| **1** System-generated invoices with the seller's name, address and TIN, a serial number of at least six digits, date, buyer's name, address and TIN, quantity, description, unit price, amount, VAT, and VATable, exempt and zero-rated sales | Yes | Billing › E-invoices / e-receipts › **Print (BIR format)** prints document type `BIR_INVOICE`. Numbers come from the approved series `E_INVOICE` and `E_RECEIPT`; the demo format is `EI-{FUND}-{YYYY}-{SEQ:6}`, and the number of digits is set in the series format. The seller comes from `bill.seller`. Lines with no tax code print as VAT-exempt, lines at a zero rate as zero-rated, and the rest as VATable. |
| 1.n "EXEMPT" on a wholly exempt taxpayer's invoice | N/A | PCSO is VAT-registered (to confirm); the template can carry the word if needed. |
| 1.o Senior citizen and PWD details | N/A | No sales to individuals with SC/PWD discounts go through billing. |
| 1.p AC number and date, series range, "valid for five years" on principal invoices, "not valid for claim of input tax" on supplementary ones | Yes | Footer of `BIR_INVOICE`, from `bir.acknowledgment-certificate`, `bir.acknowledgment-date` and `bir.invoice-series`. E-invoices and cashier receipts carry "valid for five years". E-receipts (acknowledgment receipts, supplementary under RR 7-2024) and credit and debit notes (`BILL_ADJUSTMENT_NOTE`) carry "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX" instead, on the print and on the online copy. |
| 1.q "REPRINT" on later printouts | Yes | Every print is logged. The first is marked ORIGINAL and later ones "REPRINT — COPY n", on the paper itself (`doc.print_log`). |
| 2 Invoices in duplicate | Yes | The original prints for the buyer; the duplicate is a reprint, so it is marked as one. The e-document is kept in the system. |
| 3.a General Journal: date, reference, explanation, account title or code, debit, credit | Yes | Accounting › Ledgers › General journal › **Print a book of accounts (BIR)** › General Journal (`BOOK_GENERAL_JOURNAL`). |
| 3.b General Ledger | Yes | Same menu › General Ledger (`BOOK_GENERAL_LEDGER`): each account with entries, with balance brought forward and running balance. |
| 3.c Sales Journal: date, customer's TIN, name, address, description, invoice number, amount, discount, output VAT, net sales | Yes | `BOOK_SALES_JOURNAL`: bills issued in the period, less approved credit notes (debit notes are billed as bills). Also on Billing › Credit and debit notes. |
| 3.d Purchase Journal: date, supplier's TIN, name, address, description, invoice number, amount, discount, input VAT, net purchases | Yes | `BOOK_PURCHASE_JOURNAL`: supplier invoices approved for payment. Input VAT is the VAT included in invoices of VAT-registered suppliers at `ap.input-vat-rate`. |
| 3.e Inventory Book: date, product, description, unit, price per unit, amount | Yes | `BOOK_INVENTORY`, also on Inventory › Reports: stock on hand per item at weighted-average or FIFO cost. |
| 4 Printouts and electronic copies show the taxpayer's name, address and TIN, the software name and version, who generated them, and when | Yes | Every printout and CSV carries `bir.taxpayer-name`, `bir.registered-address`, `bir.tin`, "PCSO Financial Accounting System (FAS)" with the build version (from `build-info`), the user who printed it and the date and time. |
| 5 Books and reports saved as .csv or .dat (RR 16-2006) | Yes | **Save as CSV** in every print preview (`POST /api/v1/documents/export`). The file has the BIR header, then one row per line in the book's columns. Each export is in the audit trail. |
| 6 Sales data sent to the BIR in the BIR's format | Yes, once certified | Every e-bill, e-invoice, e-receipt and cashier receipt is written in the BIR's EIS JSON format 2.1, signed (JWS RS256), encrypted and sent through the BIR's EIS API (Billing › BIR EIS queue, **BIR format**). It needs PCSO's EIS certificate number, application keys and key pair, which the BIR issues on EIS certification; until then a simulator stands in. See [bir-eis.md](bir-eis.md). |
| RMC 98-2026 e-invoice: transmitted to the buyer electronically | Yes | Each document has a private online copy that needs no sign-in, e-mailed to the buyer when issued and printed on the invoice as a QR code. The copy gives the data in the BIR's JSON format. See [bir-eis.md](bir-eis.md). |
| 7 Database backup kept for ten years (RR 17-2013) | Yes | Backup and restore-test scripts (`backend/deploy/sql/backup`, `docs/ops/backup-and-recovery.md`). The retention period is at least ten years, with legal holds; the FAS deletes nothing. |
| 8 Audit trail that can be printed | Yes | Audit log › **Print the audit trail**, or Ledgers › Print a book of accounts › Audit trail (`AUDIT_TRAIL`): every event in a period, with user, action, record and reason. The trail is append-only and hash-chained (**Verify integrity**). |
| 9 BIR Forms 2306, 2307 and 2316 | 2306 and 2307 yes; 2316 N/A | Payables › BIR 2307 › **Form**: 2307 for creditable tax, 2306 for final tax (table codes with section FINAL). Each prints on the BIR's own form, January 2018 (ENCS) (`docs/bir-forms`), with the figures in its boxes. They are printed and given to the payees. Form 2316 (compensation) is the payroll system's. |
| 10.a Receipt numbering controlled by the system | Yes | Gap-free series per document type (Administration › Numbering); a voided number stays voided. |
| 10.b Posting date is the date the transaction was entered | **For PCSO to decide** | The FAS records both: the date entered and approved, and the posting date the user gives within an open period. PCSO to confirm with its RDO whether a posting date other than the entry date is acceptable; restricting it to the entry date would be a change to the FAS. |
| 10.c A posted transaction can be voided, not changed | Yes | Posted journals, vouchers, bills and invoices are reversed or cancelled with approval; none is edited after posting. |
| 10.d The run date is the date the report was generated | Yes | Every printout shows when it was generated. |
| 10.e Users cannot edit data in system-generated reports | Yes | Reports are read-only. The printed layout is an approved template; the data is not. |
| 10.f Users cannot override edits in the programs | Yes | Rules are enforced on the server; overrides (e.g. budget) need an approved override request. |
| 10.g Each record carries the user ID of its creator | Yes | Every document keeps its preparer, and every action is in the audit trail with the user. Printed documents show who prepared, checked, approved and posted them. |
| 10.h Totals are checked and an out-of-balance condition is reported | Yes | Unbalanced journals are refused. Recovery checks (Operations) and the inventory and bank reconciliations report differences. |
| 11.a Standard procedure and approval for user access | Yes | Role grants are requested and approved by a second person (Access); segregation of duties is checked at approval. |
| 11.b A user ID is not active on two terminals at once | Yes | Signing in ends the user's other sessions (`SessionLimiter`); each is in the audit trail as "Other sessions ended". |
| 11.c, d, f Lock-out after failed sign-ins, password change every 30 days, alphanumeric passwords | Through Entra ID | Users sign in with Microsoft Entra ID. Lock-out, password age and complexity are Entra policies PCSO sets for FAS users. |
| 11.e Only administrators reach operating system commands | Yes | The application gives no operating system access; servers are PCSO's. |
| 11.g Accounting data only through authorized transactions | Yes | Database roles: the application login cannot change the logs or the schema; reporting is read-only (`database-roles.sql`, `DatabaseRolesIT`). |
| 11.h Access removed or changed on separation or transfer | Yes | Disabling a user ends their sessions; grants have end dates and can be revoked. |
| 11.i Audit trails protected from change and destruction | Yes | `aud.audit_event` is append-only (the application login is denied UPDATE and DELETE) and hash-chained. |
| 11.j–o Server rooms, air-conditioning, power and fire protection, cabling, network points, dial-up | PCSO's | PCSO's data centre. |
| 11.p Remote access over the Internet is encrypted | Yes | Served over HTTPS in production (installation guide); the session cookie is kept from scripts (HTTP-only). |
| 11.q Firewall, monitored and audited | PCSO's | PCSO's network. The application's security events and rate limits are monitored (Operations). |
| 11.r Application access needs authentication | Yes | Entra ID sign-in, or API keys and client tokens for system clients. |
| 11.s Database record changes are logged | Yes | `backend/deploy/sql/database-audit.sql` turns on SQL Server Audit: every INSERT, UPDATE and DELETE by any login, schema and permission changes, and sign-ins, recorded in files outside the database (`DatabaseAuditIT`). |
| 12.a A way to adjust sales: supplementary documents | Yes | Billing › Credit and debit notes. A credit note settles part of a bill and reverses revenue and VAT; a debit note charges more through a new bill. Each is approved by a second person. |
| 12.b Supplementary documents have unique serial numbers | Yes | Series `BILL_CREDIT_NOTE` and `BILL_DEBIT_NOTE` (demo: `CN-{FUND}-{YYYY}-{SEQ:6}`, `DN-…`), numbered on approval. |

## Filing pack

| Item | Source |
|---|---|
| Sworn statement (Annex A-1 or A-2) | PCSO, with the supplier if joint |
| System description (Annex A-3): name and version, modules, flow of transactions | [Technical manual](../manuals/technical-manual.md); [UML](uml/README.md), including the approval flows; [release notes](../manuals/release-notes.md) for the version |
| Annex B | This matrix, transcribed onto the BIR's form and signed |
| Sample printouts | Print each book from Ledgers › Print a book of accounts, a BIR-format invoice, a cashier receipt in BIR format (Cash › Cashier › **Print**), a credit note, Forms 2306 and 2307, and the audit trail |
| Permit to Issue electronic invoices; EIS certification | PCSO's RDO/LTS issues the PTI; EIS certification on eis-cert.bir.gov.ph with the developer. See [bir-eis.md §4](bir-eis.md#4-registering-what-the-developer-and-pcso-each-file) |
| Electronic books | **Save as CSV** of each book for the year (RMO 9-2021: PDF is not accepted as an electronic book) |
| Terminal list, Form 2303, SPA or board resolution | PCSO |
