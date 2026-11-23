-- Framework agreements and call-offs (MP 12.2-05; RA 12009, its IRR as PCSO applies them, CL-020). An agreement awarded
-- to a supplier fixes the unit prices of its items for a period, up to a ceiling; once approved, approved purchase
-- request lines are awarded against it by call-off, without a new canvass, at the agreed price. Call-offs never go past
-- the agreement's period, an item's maximum quantity or the ceiling.
CREATE TABLE procurement.framework_agreement (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_framework PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_framework_public UNIQUE,
    reference            NVARCHAR(60)     NOT NULL CONSTRAINT uq_framework_reference UNIQUE,   -- the contract or award number
    title                NVARCHAR(300)    NOT NULL,
    supplier_id          BIGINT           NOT NULL CONSTRAINT fk_framework_supplier REFERENCES sup.supplier (id),
    start_date           DATE             NOT NULL,
    end_date             DATE             NOT NULL,
    ceiling              DECIMAL(19,4)    NOT NULL CONSTRAINT ck_framework_ceiling CHECK (ceiling > 0),
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_framework_status CHECK (status IN ('DRAFT', 'PENDING', 'ACTIVE', 'REJECTED', 'TERMINATED')),
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_framework_period CHECK (end_date >= start_date),
    CONSTRAINT ck_framework_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);

CREATE TABLE procurement.framework_item (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_framework_item PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_framework_item_public UNIQUE,
    agreement_id  BIGINT           NOT NULL CONSTRAINT fk_framework_item_fa REFERENCES procurement.framework_agreement (id),
    line_no       INT              NOT NULL,
    item_code     NVARCHAR(50)     NULL,
    description   NVARCHAR(1000)   NOT NULL,
    unit          NVARCHAR(30)     NOT NULL,
    unit_price    DECIMAL(19,4)    NOT NULL CONSTRAINT ck_framework_item_price CHECK (unit_price > 0),
    max_quantity  DECIMAL(19,4)    NULL CONSTRAINT ck_framework_item_max CHECK (max_quantity IS NULL OR max_quantity > 0),
    CONSTRAINT uq_framework_item_line UNIQUE (agreement_id, line_no)
);

CREATE TABLE procurement.framework_call_off (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_framework_call_off PRIMARY KEY,
    agreement_id  BIGINT           NOT NULL CONSTRAINT fk_call_off_fa REFERENCES procurement.framework_agreement (id),
    item_id       BIGINT           NOT NULL CONSTRAINT fk_call_off_item REFERENCES procurement.framework_item (id),
    pr_line_id    BIGINT           NOT NULL CONSTRAINT uq_call_off_line UNIQUE CONSTRAINT fk_call_off_line REFERENCES procurement.pr_line (id),
    quantity      DECIMAL(19,4)    NOT NULL,
    amount        DECIMAL(19,4)    NOT NULL,
    called_by     BIGINT           NOT NULL,
    called_at     DATETIME2(3)     NOT NULL
);
CREATE INDEX ix_call_off_agreement ON procurement.framework_call_off (agreement_id);
GO

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'PROC_FRAMEWORK', N'Framework agreement', N'Approval of a framework agreement before call-offs are made against it (MP 12.2-05)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V7_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'PROC_FRAMEWORK';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Framework agreement approval', 'proc:po:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'PROC_FRAMEWORK' AND v.version_no = 1;
