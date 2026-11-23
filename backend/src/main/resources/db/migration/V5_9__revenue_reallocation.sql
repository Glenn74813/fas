-- Recalculation of posted revenue allocation (MP 8.1-10) only through a controlled, approved procedure: a request names
-- a game and sales date and why, keeps every sales line's old and new shares under the ratios now approved for that
-- date, and on approval by someone else re-splits the agents' (still unpaid) receivables and posts the differences.
CREATE TABLE rev.reallocation (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_reallocation PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_reallocation_public UNIQUE,
    game_code            NVARCHAR(30)     NOT NULL,
    business_date        DATE             NOT NULL,
    posting_date         DATE             NOT NULL,
    reason               NVARCHAR(1000)   NOT NULL,
    rule_version         UNIQUEIDENTIFIER NOT NULL,   -- the rev.allocation-rules version the new shares use
    lines                INT              NOT NULL,
    gross_sales          DECIMAL(19,4)    NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_realloc_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL
);
CREATE UNIQUE INDEX uq_realloc_pending ON rev.reallocation (game_code, business_date) WHERE status = 'PENDING';

-- Old and new share per sales line, fund and category (a share missing on one side is zero).
CREATE TABLE rev.reallocation_line (
    reallocation_id BIGINT        NOT NULL CONSTRAINT fk_rl_realloc REFERENCES rev.reallocation (id),
    sales_line_id   BIGINT        NOT NULL CONSTRAINT fk_rl_sales REFERENCES rev.sales_line (id),
    fund_code       NVARCHAR(30)  NOT NULL,
    category        NVARCHAR(30)  NOT NULL,
    old_rate        DECIMAL(9,8)  NOT NULL,
    old_gross       DECIMAL(19,4) NOT NULL,
    old_deduction   DECIMAL(19,4) NOT NULL,
    new_rate        DECIMAL(9,8)  NOT NULL,
    new_gross       DECIMAL(19,4) NOT NULL,
    new_deduction   DECIMAL(19,4) NOT NULL,
    CONSTRAINT pk_reallocation_line PRIMARY KEY (reallocation_id, sales_line_id, fund_code, category)
);

INSERT INTO iam.permission (code, module, description) VALUES
    ('rev:realloc:request', 'revenueallocation', N'Request the recalculation of posted revenue allocation'),
    ('rev:realloc:approve', 'revenueallocation', N'Approve recalculations of revenue allocation requested by someone else');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT DISTINCT rp.role_id, 'rev:realloc:request' FROM iam.role_permission rp WHERE rp.permission_code = 'rev:sales:upload';
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT DISTINCT rp.role_id, 'rev:realloc:approve' FROM iam.role_permission rp WHERE rp.permission_code = 'rev:sales:approve';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'REV_REALLOCATION', N'Revenue reallocation', N'Recalculation of posted revenue allocation for a game and sales date', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_9',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'REV_REALLOCATION';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Revenue review', 'rev:realloc:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'REV_REALLOCATION' AND v.version_no = 1;
