# Increment 57: exact copies of the COA forms; the notes and statements of item 17

Item 16 (form fields) and item 17 (financial statements) of the [COA references review](references-compliance/README.md),
and the user's request that the printed COA forms be exact copies of COA's own.

## 1. Changes

**Forms printed from their own workbook.** A report template can print its Excel layout as the page (the tag `{{form}}`
in the template). The filled workbook is drawn cell for cell (`documents.internal.ExcelHtml`):
- column widths, row heights and merged cells;
- borders, including the partial edges Excel draws on merged cells;
- fonts, alignment, wrapping and shading;
- drawn lines, tick boxes, text boxes and pictures;
- the print area, paper size and orientation.

Text runs over empty cells only, as in Excel. So the printout and "Save as Excel" are both the form itself, and a
workbook PCSO approves later changes both.

- **COA's GAM Volume II workbooks** (`docs/references/.../Forms`, converted to .xlsx in `docs/phase0/tools/coa-forms`): Disbursement Voucher (App. 32), Journal Entry Voucher (36), Report of Checks Issued (35), Report of Collections and Deposits (26), Liquidation Report (44), Petty Cash Voucher (48), Report of Paid PCVs (49), Report of Accountability for Accountable Forms (67).
- **PCSO's own workbooks** of the 39 supply and property reports now print the same way.
- **Lists fill the form's blank lines first,** so a form keeps its length while the entries fit; shapes below a list move with their rows.
- **The semi-expendable forms COA issues only as a scan** (COA Circular 2022-004 Annexes A.5, A.9 and A.10) print over the scan itself, cropped to the form (`docs/phase0/tools/annex_forms.py`):
  - **Inventory Transfer Report (ITR):** new document type `INVENTORY_TRANSFER_REPORT`, with the ICS number of each item.
  - **RLSDDSP:** new type `RLSDDSP`.
  - **IIRUSP:** new type `IIRUSP`.
- **IAR:** the requisitioning office, its responsibility center code, the PO date and the inspection date are filled.

The generator `ExcelLayoutsTest` (`-Dfas.excel.write=true`) builds each layout and its template from the specs in
`docs/phase0/tools/excel-layouts` (new: `coa-cash-accounting.json`).

**Financial statements**
- **Columns.** A layout can have columns, as the statement of changes in net assets/equity has one per component of equity. Each line is split by the column its accounts fall under, or goes wholly to one column (the net income to the accumulated surplus). Totals add up per column.
- **Notes to the financial statements** (`rpt.statement_note`), per year and numbered. Each note can carry a schedule: the balances of chosen accounts this year and last, or a module's schedule (`shared.reporting.NoteSchedule`). Notes are approved by someone other than the writer.
- **PPE roll-forward** (`PPE_ROLL_FORWARD`, also a note schedule), per asset account, read from the ledger: cost and accumulated depreciation and impairment at the start of the year, added, deducted, at the end, and the carrying amount.
- **Printing and export.** The statements print from a template (`FINANCIAL_STATEMENT`, this year beside last year or by column), and so do the notes (`NOTES_TO_FS`); both export to CSV like every report.

## 2. Migration

**V7_9:** `rpt.statement_note`. Layout columns are kept with the layout's lines, so they need no column of their own.

## 3. Tests

- **`ExcelHtmlTest`** draws every sample layout and COA's own workbooks.
- **`ExcelLayoutsTest`** checks the layouts and their templates against their specs.
- **`StatementDocumentsTest`** and the other document tests check each template's fields.
- **`DemoDataIT`** prints all 58 documents from the demo data.
- **`LeaseAccountingTest`** is in increment 58.
