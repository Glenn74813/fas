-- Excel layouts (increment 51): a template version may carry PCSO's own workbook of the report, filled cell by cell with
-- the document's data for "Save as Excel". It is proposed and approved with the version, so the copy in use is always
-- an approved one. No layout is seeded: the workbooks are PCSO's (docs/samples/coa-excel holds samples).
ALTER TABLE doc.template_version ADD excel_layout VARBINARY(MAX) NULL, excel_file_name NVARCHAR(200) NULL;
