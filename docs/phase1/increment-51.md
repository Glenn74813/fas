# Increment 51: COA reports as Excel copies of PCSO's workbooks

**Date:** 2026-11-11 · **Scope:** the supply, property, procurement and receiving reports of increment 49, saved as
Excel files that are copies of PCSO's own report workbooks (`docs/REPORT TEMPLATES`), filled with the system's data.

**Status:** built and tested (§3).

## 1. What was built

| Area | Delivered |
|---|---|
| Excel layouts | A document template version may now carry an **Excel layout**: PCSO's workbook of the report with placeholders where the values go. It is proposed and approved with the version (same maker-checker workflow), kept with it, and carried forward to the next version unless replaced or removed. Nothing about the format is in the code. |
| Filling | `documents.internal.ExcelTemplateRenderer` opens a copy of the approved workbook and writes the document's data into it: `{{field}}` within a cell's wording; the table's one `{{rows.field}}` row written once per line with its formatting (rows below move down); a grouped report's block (`{{groups.field}}` heading and subtotal, `{{groups.rows.field}}` lines) written once per group; amounts and quantities as numbers; true/false as a tick or "X". Titles, appendix numbers, borders, merged cells, widths, signature blocks and print setup stay as PCSO made them. The data is the printed copy's: the same report fields, who prepared, checked and approved it, and the BIR header fields. |
| Export | `POST /api/v1/documents/export-excel` returns the filled workbook; audited as `DOCUMENT_EXPORTED` (format Excel). `GET /api/v1/documents/templates/{id}/excel` downloads a version's layout for checking. |
| Screens | Every print dialog shows **Save as Excel** when the report's approved template has a layout. Document templates: the version list shows each version's layout (**Download**); a new version can **Attach workbook (.xlsx)** or **Remove** it. |
| Samples | 39 layouts in `docs/samples/coa-excel`, generated from PCSO's workbooks by `ExcelLayoutsTest` with the specs in `docs/phase0/tools/excel-layouts`. The demo portal approves them with the sample templates. |

**Mapping notes, for PCSO to confirm:** where a workbook has a column the system has no data for, it is left blank
rather than filled with another field:
- **PO summary:** "Mode of Procurement" and "Last Delivery".
- **Supplier master list:** "Eligible", "MSME" and "Date Registered".
- **Item master list:** Classification, Maximum and Date Created.
- **Reordering point:** Maximum, Issued in Period, Suggested Order and Order Value.
- **IAR and RIS monitoring:** the inspection and request details.
- **Property transactions:** From and To.
- **Transfers of accountability:** "Approved by".
- **RLSDDP register:** Source.
- **RegSPI:** the re-issue columns.
- **Physical counts:** Found and Purpose.

The IRP workbook (Invoice Receipt for Property) is not a report the system holds.

## 2. Migrations

**V7_4__excel_layouts.sql** adds `excel_layout` and `excel_file_name` to `doc.template_version`. No layout is seeded.

## 3. Test evidence

| Suite | Result |
|---|---|
| `ExcelLayoutsTest`: the 39 sample layouts match their specs and fill without leaving a placeholder | pass |
| `DemoDataIT`: all 39 reports export as filled workbooks from the demo data, with no placeholder left; the RPCPPE keeps "Appendix 73" and its title; the PAR register names PCSO and its preparer; the PTR carries its number | pass |
| `OpenApiSpecIT`, `SchemaDocsIT`, `UmlDocsTest` (regenerated) | pass |
