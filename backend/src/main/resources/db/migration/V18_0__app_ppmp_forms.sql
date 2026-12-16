-- Increment 180 (TOR 24.2.13, 24.3): the fields of the GPPB Project Procurement Management Plan (PPMP) and Annual
-- Procurement Plan (APP) forms (RA 12009 and its 2025 IRR), added to the uploaded plan rows, and amendments and
-- supplemental rows, so the PPMP and APP can be printed as of any date. Every new column is optional: uploads made
-- before this increment stay valid and print with the defaults described in AnnualProcurementPlan.

ALTER TABLE procurement.app_item ADD revision_no INT NOT NULL CONSTRAINT df_app_item_revision DEFAULT 0; -- 0 for the row as first planned; each amendment of the item adds the next number and replaces the earlier one from its upload date
ALTER TABLE procurement.app_item ADD plan_kind NVARCHAR(20) NOT NULL CONSTRAINT df_app_item_kind DEFAULT 'ORIGINAL'; -- ORIGINAL (the plan as first approved), SUPPLEMENTAL (an item added later in the year) or AMENDMENT (a change to a planned item)
ALTER TABLE procurement.app_item ADD pap_code NVARCHAR(50) NULL; -- code of the program, activity or project (PAP) in the budget, APP column "Code (PAP)"
ALTER TABLE procurement.app_item ADD project_type NVARCHAR(20) NULL; -- GOODS, INFRASTRUCTURE or CONSULTING (PPMP "Type of project"); GOODS when blank
ALTER TABLE procurement.app_item ADD expense_class NVARCHAR(10) NULL; -- MOOE or CO, the APP's estimated budget columns; from the account charged when blank
ALTER TABLE procurement.app_item ADD early_procurement BIT NULL; -- 1 if procured before the budget is enacted (early procurement activity, APP column)
ALTER TABLE procurement.app_item ADD pre_proc_conference BIT NULL; -- 1 if a pre-procurement conference is held (PPMP column)
ALTER TABLE procurement.app_item ADD proc_start NVARCHAR(30) NULL; -- start of the procurement activity, e.g. 2027-02 or Feb 2027 (PPMP column)
ALTER TABLE procurement.app_item ADD proc_end NVARCHAR(30) NULL; -- end of the procurement activity (PPMP column)
ALTER TABLE procurement.app_item ADD delivery_period NVARCHAR(50) NULL; -- expected delivery or implementation period (PPMP column)
ALTER TABLE procurement.app_item ADD posting_schedule NVARCHAR(30) NULL; -- advertisement or posting of the invitation to bid or request for quotation (APP schedule column)
ALTER TABLE procurement.app_item ADD bid_opening_schedule NVARCHAR(30) NULL; -- submission and opening of bids or quotations (APP schedule column)
ALTER TABLE procurement.app_item ADD award_schedule NVARCHAR(30) NULL; -- notice of award (APP schedule column)
ALTER TABLE procurement.app_item ADD contract_schedule NVARCHAR(30) NULL; -- contract signing (APP schedule column)
ALTER TABLE procurement.app_item ADD supporting_docs NVARCHAR(500) NULL; -- supporting documents attached to the PPMP row, e.g. technical specifications, market study
ALTER TABLE procurement.app_item ADD remarks NVARCHAR(500) NULL; -- remarks printed on the PPMP and APP; for an amendment, what changed and why
GO

ALTER TABLE procurement.app_item ADD CONSTRAINT ck_app_item_kind CHECK (plan_kind IN ('ORIGINAL', 'SUPPLEMENTAL', 'AMENDMENT'));
ALTER TABLE procurement.app_item ADD CONSTRAINT ck_app_item_type CHECK (project_type IS NULL OR project_type IN ('GOODS', 'INFRASTRUCTURE', 'CONSULTING'));
ALTER TABLE procurement.app_item ADD CONSTRAINT ck_app_item_class CHECK (expense_class IS NULL OR expense_class IN ('MOOE', 'CO'));
ALTER TABLE procurement.app_item DROP CONSTRAINT uq_app_item;
ALTER TABLE procurement.app_item ADD CONSTRAINT uq_app_item_revision UNIQUE (year_no, fund_code, org_unit_id, item_code, revision_no);
GO
