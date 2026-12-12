-- Increment 94, TOR 16.1-16.5 (billing statements): saved bill templates, editable recurring schedules, approved
-- penalty and fee adjustments, collection instructions and longer narratives, revisions and reprints of bills.

-- TOR 16.1: a saved bill template (customer, fund, office, particulars, narrative, collection instructions, lines, due
-- days) from which one-time bills and recurring schedules are generated. Not the print layout (bill.template).
CREATE TABLE bill.content_template (
    id                      BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bill_content_template PRIMARY KEY,
    public_id               UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bctpl_public UNIQUE,
    name                    NVARCHAR(200)    NOT NULL,
    description             NVARCHAR(1000)   NULL,
    customer_id             BIGINT           NULL CONSTRAINT fk_bctpl_customer REFERENCES bill.customer (id),
    fund_code               NVARCHAR(30)     NULL CONSTRAINT fk_bctpl_fund REFERENCES org.fund (code),
    org_unit_id             BIGINT           NULL CONSTRAINT fk_bctpl_unit REFERENCES org.org_unit (id),
    particulars             NVARCHAR(1000)   NOT NULL,
    narrative               NVARCHAR(MAX)    NULL,
    collection_instructions NVARCHAR(4000)   NULL,
    lines_json              NVARCHAR(MAX)    NOT NULL,
    due_days                INT              NOT NULL CONSTRAINT ck_bctpl_due CHECK (due_days BETWEEN 0 AND 365),
    status                  NVARCHAR(8)      NOT NULL CONSTRAINT ck_bctpl_status CHECK (status IN ('ACTIVE', 'RETIRED')),
    times_used              INT              NOT NULL CONSTRAINT df_bctpl_used DEFAULT 0,
    created_by              BIGINT           NOT NULL CONSTRAINT fk_bctpl_created REFERENCES iam.fas_user (id),
    created_at              DATETIME2(3)     NOT NULL,
    updated_by              BIGINT           NULL CONSTRAINT fk_bctpl_updated REFERENCES iam.fas_user (id),
    updated_at              DATETIME2(3)     NULL,
    row_version             BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_bctpl_name ON bill.content_template (name) WHERE status = 'ACTIVE';
GO

-- TOR 16.5: the narrative of a bill is long text; collection instructions (where and how to pay, contact, terms) print
-- under it, defaulting from the template, the customer or the setting bill.collection-instructions.
ALTER TABLE bill.billing_statement ALTER COLUMN narrative NVARCHAR(MAX) NULL;
ALTER TABLE bill.recurring_bill ALTER COLUMN narrative NVARCHAR(MAX) NULL;
ALTER TABLE bill.billing_statement ADD collection_instructions NVARCHAR(4000) NULL,
    content_template_id BIGINT NULL CONSTRAINT fk_bill_content_template REFERENCES bill.content_template (id),
    revision_no INT NOT NULL CONSTRAINT df_bill_revision_no DEFAULT 0;
ALTER TABLE bill.customer ADD collection_instructions NVARCHAR(4000) NULL;
ALTER TABLE bill.recurring_bill ADD collection_instructions NVARCHAR(4000) NULL,
    content_template_id BIGINT NULL CONSTRAINT fk_rbill_content_template REFERENCES bill.content_template (id),
    updated_by BIGINT NULL CONSTRAINT fk_rbill_updated REFERENCES iam.fas_user (id),
    updated_at DATETIME2(3) NULL;
GO

-- TOR 16.1: changes to a recurring schedule (lines, text, dates, status), each with its reason and before/after.
CREATE TABLE bill.recurring_change (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_recurring_change PRIMARY KEY,
    recurring_id BIGINT          NOT NULL CONSTRAINT fk_rchg_recurring REFERENCES bill.recurring_bill (id),
    changed_by   BIGINT          NOT NULL CONSTRAINT fk_rchg_user REFERENCES iam.fas_user (id),
    changed_at   DATETIME2(3)    NOT NULL,
    reason       NVARCHAR(1000)  NOT NULL,
    before_json  NVARCHAR(MAX)   NOT NULL,
    after_json   NVARCHAR(MAX)   NOT NULL
);
CREATE INDEX ix_rchg_recurring ON bill.recurring_change (recurring_id, id);

-- TOR 16.1: a penalty or fee billed at other than the computed amount (reduced, waived or increased) is approved by
-- someone other than the officer who set it (workflow BILL_CHARGE_ADJUST) before the bill can be finalized.
CREATE TABLE bill.charge_adjustment (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_charge_adjustment PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chadj_public UNIQUE,
    bill_id         BIGINT           NOT NULL CONSTRAINT fk_chadj_bill REFERENCES bill.billing_statement (id),
    of_bill_id      BIGINT           NOT NULL CONSTRAINT fk_chadj_of_bill REFERENCES bill.billing_statement (id),
    computed        DECIMAL(19, 2)   NOT NULL,
    proposed        DECIMAL(19, 2)   NOT NULL,
    detail_json     NVARCHAR(MAX)    NOT NULL,
    reason          NVARCHAR(1000)   NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_chadj_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_chadj_requested REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_chadj_decided REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_chadj_decided CHECK (status = 'PENDING' OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
    CONSTRAINT ck_chadj_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_chadj_bill ON bill.charge_adjustment (bill_id);

-- TOR 16.4: a finalized bill's wording (particulars, narrative, collection instructions, customer address as printed)
-- is revised with a reason; each revision is kept and the bill is reprinted as "Revised copy".
CREATE TABLE bill.bill_revision (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_bill_revision PRIMARY KEY,
    bill_id     BIGINT          NOT NULL CONSTRAINT fk_brev_bill REFERENCES bill.billing_statement (id),
    revision_no INT             NOT NULL,
    reason      NVARCHAR(1000)  NOT NULL,
    before_json NVARCHAR(MAX)   NOT NULL,
    after_json  NVARCHAR(MAX)   NOT NULL,
    revised_by  BIGINT          NOT NULL CONSTRAINT fk_brev_user REFERENCES iam.fas_user (id),
    revised_at  DATETIME2(3)    NOT NULL,
    CONSTRAINT uq_brev_no UNIQUE (bill_id, revision_no)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('bill:charge:approve', 'billing', N'Approve penalties and fees billed at other than the computed amount (TOR 16.1)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'bill:charge:approve' FROM iam.role r WHERE r.code = 'BILLING_SUPERVISOR';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BILL_CHARGE_ADJUST', N'Penalty and fee adjustment', N'A penalty or fee billed at other than the computed amount (TOR 16.1)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V11_4',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'BILL_CHARGE_ADJUST';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Adjustment approval', 'bill:charge:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'BILL_CHARGE_ADJUST' AND v.version_no = 1;

-- PCSO's default collection instructions printed on bills and statements (not seeded; demo value in the portal).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bill.collection-instructions', N'Default collection instructions printed on bills and statements of account when the bill, its template and the customer give none (where and how to pay, contact person, terms)', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);
