# Increment 49: COA supply, property and procurement reports in approved templates

**Date:** 2026-11-10 · **Scope:** the reports in PCSO's set (`docs/REPORT TEMPLATES`, 44 workbooks) that the system holds data for, printed through approved document templates laid out after them.

**Status:** built and tested (§3).

## 1. What was built

| Area | Delivered |
|---|---|
| Report sources | `documents.ReportDocuments`: a base for a `DocumentDataSource` made of several reports. A ref is a document's ID, an as-of date or a period `from:to`. Previews are filled from each report's field list. New sources: `fixedassets.internal.PropertyDocuments` (24 reports), `inventory.internal.InventoryDocuments` (13, including the IAR), `procurement.internal.ProcurementDocuments` (PO summary), `suppliers.internal.SupplierDocuments` (supplier master list). Each reads through the module's services, so their read permissions apply. |
| New service reads | `TransferService.get` (one PTR); `InventoryReports.movements` (stock movements for a period). |
| Templates | 39 samples in `docs/samples/coa-templates`, one per report, after PCSO's layouts: the forms keep their appendix numbers, boxes, blank lines and signature blocks. The IAR sample was redone to Appendix 62. The README lists each one and where it is printed. |
| Names on the papers | Every printed document now carries who prepared, submitted, checked, approved, issued, accepted and posted it, with dates (`preparedBy`/`preparedOn` … `postedBy`/`postedOn`, and `approvals[step, name, date]`). A document names its approval workflows and references (`DocumentDataSource.Trail`, set by `ReportDocuments.trail`). `documents.internal.DocumentSignatories` reads them from the audit trail (each action's last word: drafted, submitted, approved, issued, accepted, posted) and the latest approval: who sent it and who approved each step. With two or more steps, the first is "checked" and the last "approved". A document that posts on approval shows its approver as poster. Reports and registers without an approval show whoever prints them as preparer. Trails are set on the JEV, DV, IAR, RIS, RPCI, PAR, ICS, PTR, RPCPPE and RPCSP. The signature blocks of all templates use these fields; the field list of every type under Document templates shows them, and previews fill them with sample names. |
| Screens | Inventory › Reports, Property › Reports, Property › Forms and Procurement › Reports have **Print a COA report** (report, item/class/officer when needed, dates). **Print RIS**, **Print PAR/ICS**, **Print PTR**, **Property card**, **PPE ledger card**, **Print RPCI**, **Print RPCPPE/RPCSP**, per-item **Print form** (RLSDDP) and **Print master list** (suppliers) open the document's template. Each print is logged, so reprints are marked. |

### Mapping of PCSO's set

- **Built (39 reports):** IAR, RIS, RSMI, stock card, supplies ledger card, RPCI, item master list, available supplies, reordering point, stock movements, IAR monitoring, RIS monitoring, physical counts (inventory); PAR, ICS, PTR, property card, PPE ledger card, RPCPPE, RPCSP, IIRUP, WMR, RLSDDP, RSPI, RegSPI, SPC, SPLC, lapsing schedule, property inventory form, asset master list, PAR and ICS registers, property transactions, transfers of accountability, disposal register, RLSDDP register, property counts (property); PO summary; supplier master list.
- **Merged:** PCSO's IIRUP register and WMR register list the same disposals, so they are one disposal register.
- **Not built, no data in the system:** gate passes; the PS-DBM Certificate of Non-Availability of Stock; the contract-of-service letter of undertaking. The user master list is an administration report, outside this scope. *(Gate passes, the CNAS, the letter of undertaking and the user master list were built in [increment 59](increment-59.md).)*
- **Approximations, for PCSO to confirm:**
  - the RIS's requested/approved/issued names are left for signature (the system does not hold who requested);
  - the PPE ledger card's repair history is blank (repairs are on Property › Repairs);
  - the lapsing schedule's "depreciation this year" is the monthly amount times the months depreciated this year, capped at the accumulated amount;
  - SPC and SPLC are per semi-expendable class, as the system keeps its semi-expendable ledger per class.

## 2. Migrations

None. The templates are samples, approved under Document templates (the demo portal loads them).

## 3. Test evidence

| Suite | Result |
|---|---|
| `PropertyDocumentsTest`, `InventoryDocumentsTest`, `ProcurementDocumentsTest`, `SupplierDocumentsTest`: each report has a sample template that uses only its declared fields | pass |
| `SampleTemplatesTest` (44 samples safe and balanced) | pass |
| `DemoDataIT`: all 39 reports print from the demo data as the all-roles demo user, with no unfilled field; the printed RIS, IAR and PTR name the user who approved them in the workflow; a register names its printer as preparer | pass |
| Backend full `verify`: 182 unit and 233 integration tests (UML class diagram of `documents` regenerated) | pass, BUILD SUCCESS |
| Frontend typecheck and unit tests (90) | pass |
| Browser tests (Playwright, 44) against :8181 restarted on this build, run after its demo data finished loading ("Local portal ready"). `document-templates.spec.ts` was changed: the new "IAR Monitoring" type also matched "Inspection and Acceptance Report", so it now matches the name exactly, and it reads the copy number rather than assuming the journal was never printed | 44 pass (3.6 minutes) |
| Visual check of the printed PAR, IIRUP, lapsing schedule, property card, RIS, asset master list and RSMI (saved by `DemoDataIT` under `backend/target/coa-prints`) | laid out as PCSO's forms |

The :8181 portal was restarted on this build (its demo data was reloaded).
