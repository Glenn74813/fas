-- Phase 2: budget ledger and budget control (TOR 21; G §6). Memorandum ledger, separate from the GL.

CREATE SCHEMA bud;
GO

-- One line per fiscal year, fund, org unit and account. The account may be a summary account: a budget held there
-- covers every account below it (allotment-class budgeting). Amounts move between stages; each peso sits in exactly
-- one stage, so available = budget - (pre-commitment + commitment + actual + disbursed).
CREATE TABLE bud.budget_line (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_budget_line PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_budget_line_public UNIQUE,
    year_no         INT              NOT NULL,
    fund_code       NVARCHAR(30)     NOT NULL CONSTRAINT fk_bl_fund REFERENCES org.fund (code),
    org_unit_id     BIGINT           NOT NULL CONSTRAINT fk_bl_unit REFERENCES org.org_unit (id),
    account_id      BIGINT           NOT NULL CONSTRAINT fk_bl_account REFERENCES acct.account (id),
    original_amount DECIMAL(19,4)    NOT NULL,
    amendments      DECIMAL(19,4)    NOT NULL,
    pre_commitment  DECIMAL(19,4)    NOT NULL,
    commitment      DECIMAL(19,4)    NOT NULL,
    actual          DECIMAL(19,4)    NOT NULL,
    disbursed       DECIMAL(19,4)    NOT NULL,
    created_at      DATETIME2(3)     NOT NULL,
    created_by      BIGINT           NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT uq_budget_line UNIQUE (year_no, fund_code, org_unit_id, account_id),
    CONSTRAINT ck_bl_stages CHECK (pre_commitment >= 0 AND commitment >= 0 AND actual >= 0 AND disbursed >= 0),
    CONSTRAINT ck_bl_budget CHECK (original_amount >= 0 AND original_amount + amendments >= 0)
);

-- Every stage movement, for the budget utilization trail (TOR 21.2) and idempotency.
CREATE TABLE bud.budget_ledger_entry (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_budget_ledger PRIMARY KEY,
    budget_line_id  BIGINT          NOT NULL CONSTRAINT fk_ble_line REFERENCES bud.budget_line (id),
    entry_type      NVARCHAR(20)    NOT NULL CONSTRAINT ck_ble_type CHECK (entry_type IN ('ORIGINAL', 'AMENDMENT', 'MOVEMENT')),
    from_stage      NVARCHAR(20)    NULL,
    to_stage        NVARCHAR(20)    NULL,
    amount          DECIMAL(19,4)   NOT NULL,
    source_module   NVARCHAR(40)    NOT NULL,
    source_type     NVARCHAR(60)    NOT NULL,
    source_ref      NVARCHAR(100)   NOT NULL,
    event           NVARCHAR(40)    NOT NULL,
    entry_date      DATE            NOT NULL,
    override_id     BIGINT          NULL,
    exceeded        BIT             NOT NULL,              -- consumption went beyond available (override or soft)
    acknowledgement NVARCHAR(1000)  NULL,                  -- soft-control warning acknowledged with this reason
    idempotency_key NVARCHAR(200)   NULL,
    created_at      DATETIME2(3)    NOT NULL,
    created_by      BIGINT          NULL,
    CONSTRAINT ck_ble_stage CHECK (from_stage IS NULL OR from_stage IN ('PRE_COMMITMENT', 'COMMITMENT', 'ACTUAL', 'DISBURSED')),
    CONSTRAINT ck_ble_stage2 CHECK (to_stage IS NULL OR to_stage IN ('PRE_COMMITMENT', 'COMMITMENT', 'ACTUAL', 'DISBURSED'))
);
CREATE UNIQUE INDEX uq_ble_idempotency ON bud.budget_ledger_entry (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX ix_ble_line ON bud.budget_ledger_entry (budget_line_id, entry_date);
CREATE INDEX ix_ble_source ON bud.budget_ledger_entry (source_type, source_ref);

-- Supplemental budgets, reductions and realignments; applied only after approval (TOR 21.3).
CREATE TABLE bud.budget_amendment (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_budget_amendment PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_budget_amendment_public UNIQUE,
    year_no      INT              NOT NULL,
    kind         NVARCHAR(15)     NOT NULL CONSTRAINT ck_ba_kind CHECK (kind IN ('SUPPLEMENTAL', 'REDUCTION', 'REALIGNMENT')),
    status       NVARCHAR(20)     NOT NULL CONSTRAINT ck_ba_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    reference    NVARCHAR(100)    NULL,                   -- board resolution / authority
    reason       NVARCHAR(1000)   NOT NULL,
    requested_by BIGINT           NOT NULL CONSTRAINT fk_ba_requester REFERENCES iam.fas_user (id),
    requested_at DATETIME2(3)     NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT ck_ba_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

CREATE TABLE bud.budget_amendment_line (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_budget_amendment_line PRIMARY KEY,
    amendment_id BIGINT          NOT NULL CONSTRAINT fk_bal_amendment REFERENCES bud.budget_amendment (id),
    fund_code    NVARCHAR(30)    NOT NULL,
    org_unit_id  BIGINT          NOT NULL,
    account_id   BIGINT          NOT NULL,
    delta        DECIMAL(19,4)   NOT NULL CONSTRAINT ck_bal_delta CHECK (delta <> 0)
);

-- Requests to exceed a hard-controlled budget for one source document (G §6). Approved by someone other than the
-- requester; used once.
CREATE TABLE bud.budget_override (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_budget_override PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_budget_override_public UNIQUE,
    budget_line_id BIGINT           NOT NULL CONSTRAINT fk_bo_line REFERENCES bud.budget_line (id),
    source_type    NVARCHAR(60)     NOT NULL,
    source_ref     NVARCHAR(100)    NOT NULL,
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_bo_amount CHECK (amount > 0),
    available_at_request DECIMAL(19,4) NOT NULL,
    reason         NVARCHAR(1000)   NOT NULL,
    status         NVARCHAR(20)     NOT NULL CONSTRAINT ck_bo_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'USED')),
    requested_by   BIGINT           NOT NULL CONSTRAINT fk_bo_requester REFERENCES iam.fas_user (id),
    requested_at   DATETIME2(3)     NOT NULL,
    decided_by     BIGINT           NULL,
    decided_at     DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)  NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_bo_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE INDEX ix_bo_source ON bud.budget_override (source_type, source_ref, status);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('bud:budget:read', 'budget', N'View budgets, utilization and the budget ledger'),
    ('bud:budget:manage', 'budget', N'Upload budgets and request amendments'),
    ('bud:budget:approve', 'budget', N'Approve budget uploads and amendments'),
    ('bud:override:request', 'budget', N'Request to exceed a hard-controlled budget for a document'),
    ('bud:override:approve', 'budget', N'Approve budget overrides');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'BUDGET_OFFICER', N'Budget Officer', N'Loads budgets, requests amendments, monitors utilization.', 1, 0),
    (NEWID(), 'BUDGET_APPROVER', N'Budget Approver', N'Approves budgets, amendments and overrides.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('BUDGET_OFFICER', 'bud:budget:read'), ('BUDGET_OFFICER', 'bud:budget:manage'), ('BUDGET_OFFICER', 'imp:job:upload'),
    ('BUDGET_OFFICER', 'org:unit:read'), ('BUDGET_OFFICER', 'acct:coa:read'),
    ('BUDGET_APPROVER', 'bud:budget:read'), ('BUDGET_APPROVER', 'bud:budget:approve'), ('BUDGET_APPROVER', 'bud:override:approve'),
    ('BUDGET_APPROVER', 'org:unit:read'), ('BUDGET_APPROVER', 'acct:coa:read'), ('BUDGET_APPROVER', 'wf:delegation:create'),
    ('ACCOUNTANT', 'bud:budget:read'), ('ACCOUNTANT', 'bud:override:request'),
    ('AUDITOR', 'bud:budget:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BUDGET_AMENDMENT', N'Budget amendment', N'Supplemental budget, reduction or realignment', 0),
    (NEWID(), 'BUDGET_OVERRIDE', N'Budget override', N'Exceeding a hard-controlled budget for one document', 0),
    (NEWID(), 'IMPORT_BUDGET_LINES', N'Budget upload', N'Approved budget loaded from Excel/CSV', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('BUDGET_AMENDMENT', 'BUDGET_OVERRIDE', 'IMPORT_BUDGET_LINES');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('BUDGET_AMENDMENT', N'Budget approval', 'bud:budget:approve'),
             ('BUDGET_OVERRIDE', N'Override approval', 'bud:override:approve'),
             ('IMPORT_BUDGET_LINES', N'Budget approval', 'bud:budget:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- Control mode per fund (TOR 21.4): HARD or SOFT. A PCSO decision (CL-029); not seeded, and budget checks for a
-- fund fail with a clear message until a value is approved.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('budget.control-mode', N'Budget control for the fund: HARD (block unless an override is approved) or SOFT (warn; proceed with an acknowledged reason)',
     'STRING', 'FUND', SYSUTCDATETIME(), NULL);
