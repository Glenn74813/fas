-- Cost allocation (TOR 1.15, 2.1.15): rules that spread the balance of a cost pool (an account at an org unit, in a fund)
-- over target org units and accounts by a standard ratio, by variable figures entered for each run, or by a user-defined
-- criterion (each target's balance of a basis account over the period). Rules and runs are approved by someone other
-- than the preparer; an approved run posts its journal (INHERIT, design G §2).
CREATE TABLE acct.allocation_rule (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_allocation_rule PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_allocation_rule_public UNIQUE,
    code            NVARCHAR(30)     NOT NULL,
    name            NVARCHAR(200)    NOT NULL,
    fund_code       NVARCHAR(30)     NOT NULL CONSTRAINT fk_ar_fund REFERENCES org.fund (code),
    source_account  NVARCHAR(50)     NOT NULL,
    source_unit_id  BIGINT           NOT NULL CONSTRAINT fk_ar_source_unit REFERENCES org.org_unit (id),
    basis           NVARCHAR(10)     NOT NULL CONSTRAINT ck_ar_basis CHECK (basis IN ('RATIO', 'VARIABLE', 'CRITERIA')),
    basis_account   NVARCHAR(50)     NULL,
    basis_label     NVARCHAR(100)    NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_ar_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'SUPERSEDED', 'RETIRED')),
    replaces_id     BIGINT           NULL CONSTRAINT fk_ar_replaces REFERENCES acct.allocation_rule (id),
    prepared_by     BIGINT           NOT NULL,
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(500)    NULL,
    CONSTRAINT ck_ar_criteria CHECK ((basis = 'CRITERIA' AND basis_account IS NOT NULL) OR (basis <> 'CRITERIA' AND basis_account IS NULL))
);
CREATE UNIQUE INDEX uq_ar_code_approved ON acct.allocation_rule (code) WHERE status = 'APPROVED';
CREATE UNIQUE INDEX uq_ar_code_pending ON acct.allocation_rule (code) WHERE status = 'PENDING';

-- ratio: the target's share in percent (RATIO rules only; the shares add up to 100)
CREATE TABLE acct.allocation_target (
    rule_id        BIGINT        NOT NULL CONSTRAINT fk_at_rule REFERENCES acct.allocation_rule (id),
    line_no        INT           NOT NULL,
    org_unit_id    BIGINT        NOT NULL CONSTRAINT fk_at_unit REFERENCES org.org_unit (id),
    target_account NVARCHAR(50)  NOT NULL,
    ratio          DECIMAL(9,4)  NULL CONSTRAINT ck_at_ratio CHECK (ratio > 0 AND ratio <= 100),
    CONSTRAINT pk_allocation_target PRIMARY KEY (rule_id, line_no)
);

CREATE TABLE acct.allocation_run (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_allocation_run PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_allocation_run_public UNIQUE,
    rule_id              BIGINT           NOT NULL CONSTRAINT fk_arun_rule REFERENCES acct.allocation_rule (id),
    period_from          DATE             NOT NULL,
    period_to            DATE             NOT NULL,
    pool_amount          DECIMAL(19,2)    NOT NULL CONSTRAINT ck_arun_pool CHECK (pool_amount > 0),
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_arun_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED')),
    journal_id           BIGINT           NULL CONSTRAINT fk_arun_journal REFERENCES acct.journal (id),
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    CONSTRAINT ck_arun_period CHECK (period_to >= period_from)
);
CREATE UNIQUE INDEX uq_arun_active ON acct.allocation_run (rule_id, period_from, period_to) WHERE status IN ('PENDING', 'POSTED');

CREATE TABLE acct.allocation_run_line (
    run_id         BIGINT        NOT NULL CONSTRAINT fk_arl_run REFERENCES acct.allocation_run (id),
    line_no        INT           NOT NULL,
    org_unit_id    BIGINT        NOT NULL CONSTRAINT fk_arl_unit REFERENCES org.org_unit (id),
    target_account NVARCHAR(50)  NOT NULL,
    basis_value    DECIMAL(19,4) NOT NULL,
    share          DECIMAL(19,10) NOT NULL,
    amount         DECIMAL(19,2) NOT NULL CONSTRAINT ck_arl_amount CHECK (amount >= 0),
    CONSTRAINT pk_allocation_run_line PRIMARY KEY (run_id, line_no)
);

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:alloc:read', 'accounting', N'View cost allocation rules and runs'),
    ('acct:alloc:manage', 'accounting', N'Propose cost allocation rules and prepare allocation runs'),
    ('acct:alloc:approve', 'accounting', N'Approve cost allocation rules and runs prepared by someone else');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('ACCOUNTANT', 'acct:alloc:read'), ('ACCOUNTANT', 'acct:alloc:manage'),
             ('CHIEF_ACCOUNTANT', 'acct:alloc:read'), ('CHIEF_ACCOUNTANT', 'acct:alloc:approve'),
             ('CONTROLLER', 'acct:alloc:read'), ('AUDITOR', 'acct:alloc:read')) AS p (role_code, code)
  ON p.role_code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_ALLOC_RULE', N'Cost allocation rule', N'New or replaced cost allocation rules', 0),
    (NEWID(), 'ACCT_ALLOC_RUN', N'Cost allocation run', N'Allocation of a cost pool for a period; posts on approval', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_7',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('ACCT_ALLOC_RULE', 'ACCT_ALLOC_RUN');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Accounting review', 'acct:alloc:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type IN ('ACCT_ALLOC_RULE', 'ACCT_ALLOC_RUN') AND v.version_no = 1;
