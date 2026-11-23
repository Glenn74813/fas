-- Increment 53: medium-priority gaps of the COA references review (docs/phase1/references-compliance, items 7, 11, 13).
-- The structure of account codes, the petty cash limits and the depreciation start are PCSO's settings; none is seeded.

-- Chart of accounts (GAM Vol. III; COA Circular 2020-002): contra accounts, whose normal balance is the opposite of
-- their type (accumulated depreciation, allowances for impairment, sales discounts).
ALTER TABLE acct.account ADD contra BIT NOT NULL CONSTRAINT df_account_contra DEFAULT 0;

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('acct.code-structure', N'Structure of account codes, checked when accounts are created: JSON {"lengths": [1, 3, 5, 8], "typeByFirstDigit": {"1": "ASSET", "2": "LIABILITY", "3": "EQUITY", "4": "INCOME", "5": "EXPENSE"}}; a child''s code starts with its parent''s',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('cash.petty-cash-rules', N'Petty cash limits (GAM Vol. I ch. 6): JSON {"maxPerVoucher": 15000.00, "splitWindowDays": 1, "excludedAccounts": ["50101010"]}: the most one voucher may pay, the days within which vouchers to the same payee for the same account count together (no splitting), and the accounts petty cash may not be charged to',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- Bulk changes to existing accounts (the ACCOUNT_CHANGES import), approved like the chart upload.
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IMPORT_ACCOUNT_CHANGES', N'Chart of accounts changes upload', N'Changes to existing accounts uploaded from Excel/CSV', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V7_6',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'IMPORT_ACCOUNT_CHANGES';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Controller approval', 'acct:coa:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'IMPORT_ACCOUNT_CHANGES' AND v.version_no = 1;

-- Funds added through an approved request instead of a migration (e.g. a Printing Cost Fund, CL-011).
CREATE TABLE org.fund_request (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fund_request PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fund_request_public UNIQUE,
    code          NVARCHAR(30)     NOT NULL,
    name          NVARCHAR(100)    NOT NULL,
    reason        NVARCHAR(1000)   NOT NULL,
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_fund_request_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    requested_by  BIGINT           NOT NULL,
    requested_at  DATETIME2(3)     NOT NULL,
    decided_by    BIGINT           NULL,
    decision_reason NVARCHAR(1000) NULL,
    row_version   BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_fund_request_open ON org.fund_request (code) WHERE status = 'PENDING';

INSERT INTO iam.permission (code, module, description) VALUES
    ('org:fund:request', 'organization', N'Request a new fund'),
    ('org:fund:approve', 'organization', N'Approve a new fund');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CHIEF_ACCOUNTANT', 'org:fund:request'), ('CONTROLLER', 'org:fund:approve')) m (code, p) ON m.code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ORG_FUND', N'New fund', N'A new fund, requested by Accounting and approved by another person', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V7_6',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'ORG_FUND';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Fund approval', 'org:fund:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'ORG_FUND' AND v.version_no = 1;

-- Property (GAM Vol. I ch. 10): classes that are not depreciated (land, construction in progress) and revisions of
-- the useful life and residual value as a change in estimate.
ALTER TABLE fa.asset_class ADD depreciable BIT NOT NULL CONSTRAINT df_aclass_depreciable DEFAULT 1;
GO
ALTER TABLE fa.asset_class DROP CONSTRAINT ck_aclass_ppe;
ALTER TABLE fa.asset_class ADD CONSTRAINT ck_aclass_ppe CHECK (kind <> 'PPE' OR depreciable = 0
    OR (useful_life_months > 0 AND residual_percent >= 0 AND residual_percent < 100));

ALTER TABLE fa.asset ADD estimate_revised BIT NOT NULL CONSTRAINT df_asset_estimate_revised DEFAULT 0;

ALTER TABLE fa.asset_adjustment ADD new_life_months INT NULL, new_residual DECIMAL(19,4) NULL;
GO
ALTER TABLE fa.asset_adjustment DROP CONSTRAINT ck_adj_kind;
ALTER TABLE fa.asset_adjustment ADD CONSTRAINT ck_adj_kind CHECK (kind IN ('IMPROVEMENT', 'RECLASSIFICATION', 'ESTIMATE'));
ALTER TABLE fa.asset_adjustment DROP CONSTRAINT ck_adj_shape;
ALTER TABLE fa.asset_adjustment ADD CONSTRAINT ck_adj_shape CHECK ((kind = 'IMPROVEMENT' AND amount IS NOT NULL AND to_class_id IS NULL)
    OR (kind = 'RECLASSIFICATION' AND amount IS NULL AND from_class_id IS NOT NULL AND to_class_id IS NOT NULL AND from_class_id <> to_class_id)
    OR (kind = 'ESTIMATE' AND amount IS NULL AND to_class_id IS NULL AND new_life_months > 0 AND new_residual >= 0));
