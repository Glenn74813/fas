-- Account-determination rules (G §4): which account each business event debits or credits, by fund and document
-- subtype, effective-dated and approved (SOD-06). No account codes live in application code; none are seeded.

CREATE TABLE acct.posting_rule (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_posting_rule PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_posting_rule_public UNIQUE,
    event_type     NVARCHAR(40)     NOT NULL,          -- e.g. COLLECTION, DEPOSIT, FUND_TRANSFER, AP_INVOICE
    account_role   NVARCHAR(40)     NOT NULL,          -- e.g. UNDEPOSITED, REVENUE, TRANSFER_OUT
    fund_code      NVARCHAR(30)     NULL CONSTRAINT fk_pr_fund REFERENCES org.fund (code),   -- null = any fund
    subtype        NVARCHAR(40)     NULL,              -- e.g. nature of collection; null = any
    account_code   NVARCHAR(50)     NOT NULL,
    description    NVARCHAR(300)    NULL,
    effective_from DATE             NOT NULL,
    effective_to   DATE             NULL,
    status         NVARCHAR(20)     NOT NULL CONSTRAINT ck_pr_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    reason         NVARCHAR(1000)   NOT NULL,
    requested_by   BIGINT           NOT NULL CONSTRAINT fk_pr_requester REFERENCES iam.fas_user (id),
    requested_at   DATETIME2(3)     NOT NULL,
    decided_by     BIGINT           NULL,
    decided_at     DATETIME2(3)     NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_pr_period CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_pr_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_posting_rule ON acct.posting_rule (event_type, account_role, fund_code, subtype, effective_from)
    WHERE status = 'APPROVED';
CREATE INDEX ix_posting_rule_lookup ON acct.posting_rule (event_type, account_role, status) INCLUDE (fund_code, subtype, effective_from, effective_to);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:rule:manage', 'accounting', N'Propose account-determination (posting) rules'),
    ('acct:rule:approve', 'accounting', N'Approve account-determination (posting) rules'),
    ('acct:control_account:manual_adjust', 'accounting', N'Post manual journal lines to control accounts (G §5)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CHIEF_ACCOUNTANT', 'acct:rule:manage'), ('CHIEF_ACCOUNTANT', 'acct:control_account:manual_adjust'),
    ('CONTROLLER', 'acct:rule:approve')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_POSTING_RULE', N'Posting rule', N'New or changed account-determination rule', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_5',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'ACCT_POSTING_RULE';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Controller approval', 'acct:rule:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'ACCT_POSTING_RULE' AND v.version_no = 1;
