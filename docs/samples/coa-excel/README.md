# Sample Excel layouts (COA reports)

Each workbook here is one of PCSO's own report workbooks (`docs/REPORT TEMPLATES`) with its sample data replaced by
placeholders. Attached to a report's document template, it is what **Save as Excel** fills: the workbook stays exactly
as PCSO made it (titles, appendix numbers, borders, merged cells, column widths, signature blocks, print setup) and the
system writes the report's data into its cells.

- `{{field}}` in a cell is replaced by the value, within the cell's own wording ("Fund Cluster: {{fundCluster}}").
  `{{total.amount}}` reads a field of an object.
- The table keeps one row with `{{rows.field}}` placeholders; it is written once per line, each copy with the row's
  formatting, and the rows below move down.
- A grouped report (the lapsing schedule) keeps one block: the group's heading and subtotal rows with
  `{{groups.field}}`, and its line row with `{{groups.rows.field}}`. The block is written once per group.
- A cell that is exactly one amount or quantity placeholder is written as a number. A true/false field puts a tick
  ("✓") in its own cell, or an "X" inside text such as "[{{complete}}] Complete".
- Where PCSO's workbook has a column the system holds no data for (e.g. "Mode of Procurement" on the PO summary), the
  column is left blank rather than filled with something else.

The layouts are generated from the workbooks by `ExcelLayoutsTest` with the specs in
`docs/phase0/tools/excel-layouts/*.json` (cell texts, and per table the row kept and the sample rows removed):

    ./mvnw test -Dtest=ExcelLayoutsTest -Dfas.excel.write=true

They are samples. PCSO approves the layouts it uses under Document templates (a new template version with the workbook
attached); the demo portal loads these with the sample templates.

| Report | PCSO workbook |
|---|---|
| `ASSET_MASTER_LIST` | Asset_Master_List_20261110.xlsx |
| `AVAILABLE_SUPPLIES` | Available_Supplies_20261110.xlsx |
| `DISPOSAL_REGISTER` | IIRUP_Register_20260101-20261110.xlsx |
| `IAR_MONITORING` | IAR_Monitoring_20260101-20261110.xlsx |
| `ICS_REGISTER` | ICS_Register_20260101-20261110.xlsx |
| `IIRUP` | IIRUP_20261110.xlsx |
| `INSPECTION_ACCEPTANCE_REPORT` | IAR_IAR-2026-0005.xlsx |
| `INVENTORY_COUNTS` | Physical_Counts_20260101-20261110.xlsx |
| `INVENTORY_CUSTODIAN_SLIP` | ICS_ICS-2026-10-0005.xlsx |
| `ITEM_MASTER_LIST` | Item_Master_List_20261110.xlsx |
| `LAPSING_SCHEDULE` | LapsingSchedule_20261110.xlsx |
| `PAR_REGISTER` | PAR_Register_20260101-20261110.xlsx |
| `PO_SUMMARY` | PO_Summary_20260101-20261110.xlsx |
| `PPE_LEDGER_CARD` | PPELedgerCard_PROP-2026-DT001.xlsx |
| `PROPERTY_ACKNOWLEDGMENT_RECEIPT` | PAR_REQ-2026-10-0009.xlsx |
| `PROPERTY_CARD` | PropertyCard_PROP-2026-DT001.xlsx |
| `PROPERTY_COUNTS` | Physical_Counts_20260101-20261110.xlsx |
| `PROPERTY_INVENTORY_FORM` | PIF_Carlo_Bautista_20261110.xlsx |
| `PROPERTY_TRANSACTIONS` | Property_Transactions_20260101-20261110.xlsx |
| `PROPERTY_TRANSFER_REPORT` | PTR_PRS-2026-10-0003.xlsx |
| `REGSPI` | RegSPI_20260101-20261110.xlsx |
| `REORDERING_POINT` | Reordering_Point_20260101-20261110.xlsx |
| `REQUISITION_ISSUE_SLIP` | RIS_RIS-2026-10-0007.xlsx |
| `RIS_MONITORING` | RIS_Monitoring_20260101-20261110.xlsx |
| `RLSDDP` | RLSDDP_20261110.xlsx |
| `RLSDDP_REGISTER` | RLSDDP_Register_20260101-20261110.xlsx |
| `RPCI` | RPCI_20261110.xlsx |
| `RPCPPE` | RPCPPE_20261110.xlsx |
| `RPCSP` | RPCSP_20261110.xlsx |
| `RSMI` | RSMI_November_2026.xlsx |
| `RSPI` | RSPI_20260101-20261110.xlsx |
| `RTA_REGISTER` | RTA_Register_20260101-20261110.xlsx |
| `SEMI_EXPENDABLE_LEDGER_CARD` | SPLC_ITEM-00007.xlsx |
| `SEMI_EXPENDABLE_PROPERTY_CARD` | SPC_ITEM-00007.xlsx |
| `STOCK_CARD` | StockCard_ITEM-00002.xlsx |
| `STOCK_MOVEMENTS` | Stock_Movements_20260101-20261110.xlsx |
| `SUPPLIER_MASTER_LIST` | Supplier_Master_List_20261110.xlsx |
| `SUPPLIES_LEDGER_CARD` | SuppliesLedgerCard_ITEM-00002.xlsx |
| `WASTE_MATERIALS_REPORT` | WMR_20261110.xlsx |
