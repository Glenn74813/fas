# Increment 61: COA's own layouts for the property and supply forms

A check of every printed form against COA's own form files (GAM Volume II workbooks, COA Circular 2022-004 annexes)
found the cash and accounting forms exact, and eleven property and supply forms short of COA's: they printed from the
layouts PCSO supplied. This increment prints them from COA's layouts.

## What changed

- **Ten forms switched** to COA's workbooks: RPCI (App. 66), RPCPPE (73), RPCSP (Annex A.8), RLSDDP (75), SPLC
  (Annex A.2), ICS (Annex A.3), PAR (71), Property Card (69), IIRUP (74) and WMR (65). The table in
  `docs/samples/coa-templates/README.md` lists what each gained.
- **New form:** the Receipt of Returned Semi-expendable Property (RRSP, Annex A.6), drawn on the workbook of its sister form for a return
  to storage (Property › Transfers and returns, **Print RRSP**).
- **Layout generator** (`ExcelLayoutsTest`): a spec can now tick a drawn box (`ticks`), hide a column (`hide`), widen a
  column (`widths`), open a merged box (`unmerge`), keep a signature line (`line`), and write the list on the form's
  own blank lines when its first line is ruled differently (`likeNext`).
- **Renderer:** a field in a drawn box is filled; a true/false field ticks the box.
- **Data:** `positionOffice` on the PAR and ICS; `inventoryType` and the accountable officer fields on the RPCI; the
  accountable officer fields on the RPCSP; the WMR numbers its ten lines.

## Left for PCSO

- Approve the new versions under Administration › Document templates; PCSO's earlier layouts stay in
  `docs/REPORT TEMPLATES`.
- The General Journal and General Ledger follow the BIR book format, not GAM Appendices 1 and 5 (open question: do the
  BIR books replace the GAM books).
- The officer clearance is PCSO's own layout, not CS Form No. 7 (Revised 2018); the CSC form is not in
  `docs/references`.
- No printed template yet for the Order of Payment (App. 28), Purchase Request (60), Purchase Order (61), Subsidiary
  Ledger (6), Bank Reconciliation Statement (81) and the cash journals (2-4).
