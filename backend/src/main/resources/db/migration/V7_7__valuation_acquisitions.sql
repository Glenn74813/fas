-- Increment 54: medium-priority gaps of the COA references review (items 8, 9 and 10): property acquired other than by
-- purchase, the allowance for impairment of receivables, and inventory written down to net realizable value. The
-- expected loss rates are PCSO's setting (none seeded); accounts come from posting rules PCSO approves.

-- Property donated, transferred in from another agency, or built (GAM Vol. I ch. 10).
ALTER TABLE fa.asset DROP CONSTRAINT ck_asset_source;
GO
ALTER TABLE fa.asset ALTER COLUMN source NVARCHAR(14) NOT NULL;
GO
ALTER TABLE fa.asset ADD CONSTRAINT ck_asset_source CHECK (source IN ('IAR', 'OPENING', 'DONATION', 'TRANSFER_IN', 'CONSTRUCTION'));

-- Allowance for impairment of agents' receivables from a provision matrix (PFRS 9; GAM Vol. I ch. 7).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ar.impairment-rates', N'Expected credit loss rates of agents'' receivables by days since the sales date: JSON list of {"overDays": 0, "rate": 0.01}; a receivable takes the rate of the largest overDays it has reached',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);

CREATE TABLE ar.impairment_allowance (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_impairment_allowance PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_allowance_public UNIQUE,
    as_of             DATE             NOT NULL,
    fund_code         NVARCHAR(30)     NOT NULL CONSTRAINT fk_allowance_fund REFERENCES org.fund (code),
    org_unit_id       BIGINT           NOT NULL CONSTRAINT fk_allowance_unit REFERENCES org.org_unit (id),
    receivables       DECIMAL(19,4)    NOT NULL,      -- open receivables of the fund on the date
    required          DECIMAL(19,4)    NOT NULL,      -- the allowance the rates require
    current_allowance DECIMAL(19,4)    NOT NULL,      -- the allowance already in the ledger
    adjustment        DECIMAL(19,4)    NOT NULL,      -- posted: positive adds to the allowance, negative reduces it
    reason            NVARCHAR(1000)   NOT NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_allowance_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id        UNIQUEIDENTIFIER NULL,
    prepared_by       BIGINT           NOT NULL,
    prepared_at       DATETIME2(3)     NOT NULL,
    decided_by        BIGINT           NULL,
    decision_reason   NVARCHAR(1000)   NULL,
    CONSTRAINT ck_allowance_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);

-- Inventory written down to net realizable value (GAM Vol. I ch. 8); the stock card shows a REVALUE line.
CREATE TABLE inv.write_down (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_write_down PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_write_down_public UNIQUE,
    item_id           BIGINT           NOT NULL CONSTRAINT fk_write_down_item REFERENCES inv.item (id),
    warehouse_id      BIGINT           NOT NULL CONSTRAINT fk_write_down_wh REFERENCES inv.warehouse (id),
    fund_code         NVARCHAR(30)     NOT NULL,
    write_down_date   DATE             NOT NULL,
    quantity          DECIMAL(19,4)    NOT NULL,      -- on hand when prepared
    cost_before       DECIMAL(19,4)    NOT NULL,
    nrv_per_unit      DECIMAL(19,4)    NOT NULL CONSTRAINT ck_write_down_nrv CHECK (nrv_per_unit >= 0),
    write_down        DECIMAL(19,4)    NOT NULL,      -- recomputed at approval
    basis             NVARCHAR(1000)   NOT NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_write_down_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id        UNIQUEIDENTIFIER NULL,
    prepared_by       BIGINT           NOT NULL,
    prepared_at       DATETIME2(3)     NOT NULL,
    decided_by        BIGINT           NULL,
    decision_reason   NVARCHAR(1000)   NULL,
    CONSTRAINT ck_write_down_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);

ALTER TABLE inv.stock_movement DROP CONSTRAINT ck_mov_type;
ALTER TABLE inv.stock_movement ADD CONSTRAINT ck_mov_type CHECK (movement_type IN ('RECEIPT', 'ISSUE', 'TRANSFER', 'ADJUST', 'RETURN', 'REVALUE'));

INSERT INTO iam.permission (code, module, description) VALUES
    ('ar:allowance:prepare', 'accountsreceivable', N'Prepare the allowance for impairment of receivables'),
    ('ar:allowance:approve', 'accountsreceivable', N'Approve the allowance for impairment of receivables');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('AR_ACCOUNTANT', 'ar:allowance:prepare'), ('ACCOUNTANT', 'ar:allowance:prepare'), ('CHIEF_ACCOUNTANT', 'ar:allowance:approve')) m (code, p)
    ON m.code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AR_ALLOWANCE', N'Allowance for impairment', N'The allowance for impairment of receivables computed from the approved loss rates', 0),
    (NEWID(), 'INV_WRITE_DOWN', N'Inventory write-down', N'Inventory written down to net realizable value', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V7_7',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('AR_ALLOWANCE', 'INV_WRITE_DOWN');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('AR_ALLOWANCE', N'Chief Accountant approval', 'ar:allowance:approve'),
             ('INV_WRITE_DOWN', N'Inventory approval', 'inv:adjust:approve')) s (document_type, step_name, permission) ON s.document_type = d.document_type
WHERE v.version_no = 1;
