# COA's own form workbooks (GAM Volume II)

COA's workbooks of the Government Accounting Manual, Volume II (`docs/references/Volume-II-.../Forms/*.xls`), converted to
.xlsx unchanged, so the Excel layouts of the COA forms are made from COA's own sheets:

    soffice --headless --convert-to xlsx --outdir docs/phase0/tools/coa-forms "docs/references/Volume-II-Accounting-Books-Registries-Records-Forms-and-Reports/Forms/Appendix 32 - DV.xls"

The specs in `../excel-layouts/coa-cash-accounting.json` say where each document's data goes (source `coa:<file>`), and
`ExcelLayoutsTest` (`-Dfas.excel.write=true`) writes the layouts to `docs/samples/coa-excel` with templates that print them
(`{{form}}`). The manual's page numbers are left out of the copies.
