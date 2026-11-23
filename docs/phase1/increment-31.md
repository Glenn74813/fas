# Increment 31: Document templates and COA-format sample forms

**Date:** 2026-10-26 · **Scope:** a registry of versioned, approved templates for everything the system prints (TOR 1.22), and the outputs waiting for PCSO formats as samples in COA form:
- the Journal Entry Voucher, the Disbursement Voucher and the Inspection and Acceptance Report (GAM forms; MP 10.4-01);
- the supplier confirmation letter (TOR 14.3);
- the transmittal slip (TOR 13.15).

**Status:** built and tested on SQL Server 2025 (§3). The samples are not built in: they are files PCSO reviews and loads (§2). The open points are in CL-096. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Template registry | One template in use per document type, with every version kept.<br>• A new version is proposed by the configuration maker (`doc:template:manage`) with what changed and on whose authority.<br>• Someone else approves it (workflow **DOC_TEMPLATE**, `doc:template:approve`), and it then supersedes the version in use.<br>• Only one version waits per type. | TOR 1.22 |
| Template language | A small logic-less language (a subset of Mustache):<br>• `{{field}}` shows a value, always HTML-escaped;<br>• `{{#lines}}…{{/lines}}` repeats a section for each line;<br>• `{{^x}}…{{/x}}` shows a section when empty.<br>Scripts, frames, event handlers and `javascript:` links are refused when proposed. Unbalanced sections are refused too. Documents are shown in a sandboxed frame. | TOR 1.22, MP 16 |
| Document data | Each module supplies the fields of the documents it owns, with its own access checks:<br>• accounting: the Journal Entry Voucher;<br>• payables: the Disbursement Voucher, with its accounting entry (expense, withholding taxes, payable) and the amount in words; the supplier confirmation letter of approved unpaid vouchers as of a date; and the transmittal slip of chosen vouchers;<br>• inventory: the Inspection and Acceptance Report.<br>Each type also has synthetic sample data for previews. | TOR 1.22, 13.15, 14.3; MP 10.4-01 |
| Print log | Every print is logged with the template version, who printed it and when. The first copy says ORIGINAL; later ones say "REPRINT — COPY n" on the paper itself. | MP 10.4-01 |
| UI | **Administration › Document templates** lists each document with the version in use and any version waiting. It shows the fields, the versions with their status, *Preview* with sample data, and *New version* (HTML editor, change note, *Submit for approval*). Templates appear in **Approvals**.<br>Printing:<br>• journals: **Print JEV**;<br>• vouchers: **Print DV**, plus **Transmittal slip** on the voucher list (choose vouchers, the receiving office and the purpose);<br>• the supplier ledger: **Confirmation letter** as of a date;<br>• IARs: **Print IAR**.<br>Each print opens in a frame with *Print*. | MP §21 |
| Demo portal | The five sample templates are loaded and approved by Ivan and Joy, so every print works. | — |

## 2. The sample forms (`docs/samples/coa-templates`)

| File | Follows |
|---|---|
| `JOURNAL_ENTRY_VOUCHER.html` | COA JEV (GAM): entity name, fund cluster, JEV no. and date; the Collection, Check Disbursement, Cash Disbursement and Others boxes; Responsibility Center, Accounts and Explanation, UACS Object Code, Post. Ref., Debit and Credit; prepared and certified-correct signatories |
| `DISBURSEMENT_VOUCHER.html` | COA DV (GAM): mode of payment; payee, TIN, ORS/BURS no. and address; particulars, responsibility center, MFO/PAP and amount; boxes **A** (certified necessary and lawful), **B** (accounting entry), **C** (cash available, documents complete), **D** (approved for payment, amount in words) and **E** (receipt of payment) |
| `INSPECTION_ACCEPTANCE_REPORT.html` | COA IAR (GAM): supplier, PO, invoice and IAR numbers; stock or property no., description, unit and quantity; the inspection block (inspection officer or committee) and the acceptance block (complete or partial; supply and/or property custodian) |
| `SUPPLIER_CONFIRMATION.html` | TOR 14.3, as an audit confirmation of accounts payable: the balance per PCSO's records with its vouchers, and a reply slip to the COA audit team |
| `TRANSMITTAL_SLIP.html` | TOR 13.15: the vouchers with payee, particulars and amount, total, and the transmitted-by and received-by signatures |

Each sample says in a small footer that it is a sample following the GAM form, for PCSO's confirmation. PCSO edits or replaces them through **Document templates**, and every change is approved and kept.

## 3. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 147 | pass |
| of which new: **TemplateRendererTest** (2), **DocumentFormatTest** (1), **SampleTemplatesTest** (1) | 4 | pass |
| SQL Server ITs from increments 1–30 | 182 | pass |
| **DocumentTemplatesIT** (new):<br>• the five document types are listed, and an AP clerk cannot see them;<br>• an event handler in a template and a blank change note are refused; a second version waits behind the first, and the proposer cannot approve;<br>• the preview uses sample data only;<br>• a posted journal prints as a JEV through the sample template with its number, amounts and escaped text, marked ORIGINAL; the second print says "REPRINT — COPY 2"; both are logged;<br>• an AP clerk cannot print a journal;<br>• version 2 supersedes version 1, and the next print uses it (copy 3). | 1 | pass |
| **Total** | **330** | **pass** |

The formats test covers amounts, dates and pesos in words, e.g. "One million twenty-one pesos and 25/100 only".

Frontend: typecheck and 61 tests pass. The API contract covers 400 spec paths.

E2E: 29 tests, all passing. New: Ben prints the demo opening-balance journal as a JEV (ORIGINAL, with the entity name), then again (REPRINT — COPY 2). Ivan sees all five documents with version 1 in use.

## 4. Migrations

`V6_0__document_templates.sql` adds:
- `doc.template_version`, with one in use and one waiting per type;
- `doc.print_log`;
- the three `doc:template:*` permissions;
- workflow DOC_TEMPLATE.

No template is seeded. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. More PCSO outputs as COA-format samples:
   - the Statements of Prize, Charity and Operating Fund Utilization, as statement layouts (MP-5.6-10/11/12);
   - the Official Receipt and the Report of Collections and Deposits;
   - the check, and the Bank Reconciliation Statement.
2. Continue the gap list of increment 29 §5: a shared document lifecycle and status history (MP-5.2-01/02).
