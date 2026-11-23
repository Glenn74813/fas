-- Phase 2: chart of accounts, fiscal periods, journals and general ledger (TOR 2-7; G §1-§9; D §2).

CREATE SCHEMA acct;
GO

-- Chart of accounts: a stable code and type, with effective-dated versions of everything that can change
-- (TOR 3.4, 3.7: changes keep history; reports use the structure in force on their date).
CREATE TABLE acct.account (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_account PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_account_public UNIQUE,
    code         NVARCHAR(50)     NOT NULL CONSTRAINT uq_account_code UNIQUE,   -- alphanumeric (TOR 3.2)
    account_type NVARCHAR(10)     NOT NULL CONSTRAINT ck_account_type CHECK (account_type IN ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE')),
    created_at   DATETIME2(3)     NOT NULL,
    created_by   BIGINT           NULL,
    row_version  BIGINT           NOT NULL
);

CREATE TABLE acct.account_version (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_account_version PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_account_version_public UNIQUE,
    account_id        BIGINT           NOT NULL CONSTRAINT fk_av_account REFERENCES acct.account (id),
    name              NVARCHAR(1000)   NOT NULL,                             -- at least 500 characters (TOR 3.3)
    parent_account_id BIGINT           NULL CONSTRAINT fk_av_parent REFERENCES acct.account (id),
    postable          BIT              NOT NULL,                             -- leaf accounts take entries
    control_account   BIT              NOT NULL,                             -- requires a subledger reference
    subledger_type    NVARCHAR(30)     NULL,
    active            BIT              NOT NULL,                             -- inactive = no new entries (TOR 1.9)
    valid_from        DATE             NOT NULL,
    valid_to          DATE             NULL,
    change_reason     NVARCHAR(500)    NOT NULL,
    created_at        DATETIME2(3)     NOT NULL,
    created_by        BIGINT           NULL,
    row_version       BIGINT           NOT NULL,
    CONSTRAINT uq_av_from UNIQUE (account_id, valid_from),
    CONSTRAINT ck_av_period CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_av_not_own_parent CHECK (parent_account_id IS NULL OR parent_account_id <> account_id),
    CONSTRAINT ck_av_control_needs_type CHECK (control_account = 0 OR subledger_type IS NOT NULL)
);
CREATE INDEX ix_av_effective ON acct.account_version (valid_from, valid_to) INCLUDE (account_id, parent_account_id, postable, active);

-- Proposed chart-of-accounts changes, applied only after approval (SOD-06).
CREATE TABLE acct.account_change (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_account_change PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_account_change_public UNIQUE,
    account_code NVARCHAR(50)     NOT NULL,
    change_type  NVARCHAR(10)     NOT NULL CONSTRAINT ck_ac_type CHECK (change_type IN ('CREATE', 'CHANGE')),
    payload_json NVARCHAR(MAX)    NOT NULL,
    status       NVARCHAR(20)     NOT NULL CONSTRAINT ck_ac_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    requested_by BIGINT           NOT NULL CONSTRAINT fk_ac_requester REFERENCES iam.fas_user (id),
    requested_at DATETIME2(3)     NOT NULL,
    reason       NVARCHAR(500)    NOT NULL,
    decided_by   BIGINT           NULL CONSTRAINT fk_ac_decider REFERENCES iam.fas_user (id),
    decided_at   DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000) NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT ck_ac_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- Fiscal years and accounting periods: 12 regular periods plus adjustment periods (TOR 5.1: at least 15 in total).
CREATE TABLE acct.fiscal_year (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fiscal_year PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fiscal_year_public UNIQUE,
    year_no     INT              NOT NULL CONSTRAINT uq_fiscal_year UNIQUE,
    start_date  DATE             NOT NULL,
    end_date    DATE             NOT NULL,
    created_at  DATETIME2(3)     NOT NULL,
    created_by  BIGINT           NULL,
    row_version BIGINT           NOT NULL,
    CONSTRAINT ck_fy_dates CHECK (end_date > start_date)
);

CREATE TABLE acct.accounting_period (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_accounting_period PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_period_public UNIQUE,
    fiscal_year_id BIGINT           NOT NULL CONSTRAINT fk_period_year REFERENCES acct.fiscal_year (id),
    period_no      INT              NOT NULL,
    kind           NVARCHAR(10)     NOT NULL CONSTRAINT ck_period_kind CHECK (kind IN ('REGULAR', 'ADJUSTMENT')),
    name           NVARCHAR(40)     NOT NULL,
    start_date     DATE             NOT NULL,
    end_date       DATE             NOT NULL,
    status         NVARCHAR(12)     NOT NULL CONSTRAINT ck_period_status CHECK (status IN ('FUTURE', 'OPEN', 'SOFT_CLOSED', 'HARD_CLOSED')),
    row_version    BIGINT           NOT NULL,
    CONSTRAINT uq_period_no UNIQUE (fiscal_year_id, period_no),
    CONSTRAINT ck_period_dates CHECK (end_date >= start_date)
);
CREATE INDEX ix_period_dates ON acct.accounting_period (start_date, end_date) INCLUDE (kind, status);

CREATE TABLE acct.period_status_history (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_period_history PRIMARY KEY,
    period_id   BIGINT          NOT NULL CONSTRAINT fk_ph_period REFERENCES acct.accounting_period (id),
    from_status NVARCHAR(12)    NOT NULL,
    to_status   NVARCHAR(12)    NOT NULL,
    changed_by  BIGINT          NULL,
    changed_at  DATETIME2(3)    NOT NULL,
    reason      NVARCHAR(1000)  NOT NULL
);

-- Requests to reopen a closed period: applied only after approval (G §9).
CREATE TABLE acct.period_reopen_request (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_reopen PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_reopen_public UNIQUE,
    period_id    BIGINT           NOT NULL CONSTRAINT fk_reopen_period REFERENCES acct.accounting_period (id),
    status       NVARCHAR(20)     NOT NULL CONSTRAINT ck_reopen_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    requested_by BIGINT           NOT NULL,
    requested_at DATETIME2(3)     NOT NULL,
    reason       NVARCHAR(1000)   NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT ck_reopen_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- Journals (TOR 4; G §2-§3).
CREATE TABLE acct.journal (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_journal PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_journal_public UNIQUE,
    journal_no       NVARCHAR(60)     NULL,                     -- assigned at posting (TOR 4.1)
    journal_type     NVARCHAR(12)     NOT NULL CONSTRAINT ck_journal_type CHECK (journal_type IN ('MANUAL', 'IMPORTED', 'SYSTEM', 'REVERSAL')),
    source_module    NVARCHAR(40)     NOT NULL,
    source_ref       NVARCHAR(100)    NULL,
    document_date    DATE             NOT NULL,
    posting_date     DATE             NOT NULL,
    period_id        BIGINT           NULL CONSTRAINT fk_journal_period REFERENCES acct.accounting_period (id),
    adjustment       BIT              NOT NULL,                 -- posts to an adjustment period
    description      NVARCHAR(2000)   NOT NULL,
    currency         NCHAR(3)         NOT NULL,
    total_debit      DECIMAL(19,4)    NOT NULL,
    total_credit     DECIMAL(19,4)    NOT NULL,
    status           NVARCHAR(20)     NOT NULL CONSTRAINT ck_journal_status CHECK (status IN
                         ('DRAFT', 'PENDING_APPROVAL', 'POSTED', 'REJECTED', 'CANCELLED', 'REVERSED')),
    prepared_by      BIGINT           NULL CONSTRAINT fk_journal_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_journal_approver REFERENCES iam.fas_user (id),
    approved_at      DATETIME2(3)     NULL,
    posted_at        DATETIME2(3)     NULL,
    reversal_of_id   BIGINT           NULL CONSTRAINT fk_journal_reversal_of REFERENCES acct.journal (id),
    reversed_by_id   BIGINT           NULL CONSTRAINT fk_journal_reversed_by REFERENCES acct.journal (id),
    auto_reverse_on  DATE             NULL,                     -- accrual auto-reversal date (TOR 4.7)
    idempotency_key  NVARCHAR(150)    NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,             -- approval of a manual journal or reversal
    decision_reason  NVARCHAR(1000)   NULL,
    row_version      BIGINT           NOT NULL,
    CONSTRAINT ck_journal_balanced CHECK (status NOT IN ('POSTED', 'REVERSED') OR total_debit = total_credit),
    CONSTRAINT ck_journal_posted_complete CHECK (status NOT IN ('POSTED', 'REVERSED') OR (journal_no IS NOT NULL AND period_id IS NOT NULL AND posted_at IS NOT NULL)),
    CONSTRAINT ck_journal_sod CHECK (approved_by IS NULL OR prepared_by IS NULL OR approved_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_journal_no ON acct.journal (journal_no) WHERE journal_no IS NOT NULL;
CREATE UNIQUE INDEX uq_journal_idempotency ON acct.journal (idempotency_key) WHERE idempotency_key IS NOT NULL;
-- At most one live reversal per journal; rejected or cancelled reversal requests do not count.
CREATE UNIQUE INDEX uq_journal_one_reversal ON acct.journal (reversal_of_id)
    WHERE reversal_of_id IS NOT NULL AND status IN ('DRAFT', 'PENDING_APPROVAL', 'POSTED');
CREATE INDEX ix_journal_posting ON acct.journal (status, posting_date);
CREATE INDEX ix_journal_source ON acct.journal (source_module, source_ref);

CREATE TABLE acct.journal_line (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_journal_line PRIMARY KEY,
    journal_id     BIGINT          NOT NULL CONSTRAINT fk_jl_journal REFERENCES acct.journal (id),
    line_no        INT             NOT NULL,
    account_id     BIGINT          NOT NULL CONSTRAINT fk_jl_account REFERENCES acct.account (id),
    fund_code      NVARCHAR(30)    NOT NULL CONSTRAINT fk_jl_fund REFERENCES org.fund (code),
    org_unit_id    BIGINT          NOT NULL CONSTRAINT fk_jl_org_unit REFERENCES org.org_unit (id),
    description    NVARCHAR(1000)  NULL,
    debit          DECIMAL(19,4)   NOT NULL,
    credit         DECIMAL(19,4)   NOT NULL,
    subledger_type NVARCHAR(30)    NULL,
    subledger_ref  NVARCHAR(100)   NULL,
    CONSTRAINT uq_jl_line UNIQUE (journal_id, line_no),
    CONSTRAINT ck_jl_one_side CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0))
);
CREATE INDEX ix_jl_account ON acct.journal_line (account_id, fund_code, org_unit_id) INCLUDE (journal_id, debit, credit);

-- Balances per account, fund, org unit and period, maintained in the posting transaction (G §3 step 6).
CREATE TABLE acct.gl_balance (
    account_id   BIGINT        NOT NULL CONSTRAINT fk_gb_account REFERENCES acct.account (id),
    fund_code    NVARCHAR(30)  NOT NULL,
    org_unit_id  BIGINT        NOT NULL,
    period_id    BIGINT        NOT NULL CONSTRAINT fk_gb_period REFERENCES acct.accounting_period (id),
    debit_total  DECIMAL(19,4) NOT NULL,
    credit_total DECIMAL(19,4) NOT NULL,
    CONSTRAINT pk_gl_balance PRIMARY KEY (account_id, fund_code, org_unit_id, period_id)
);

-- Universal trace from business documents to the journals they produced (G §2, drill-down).
CREATE TABLE acct.posting_link (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_posting_link PRIMARY KEY,
    source_type NVARCHAR(60)    NOT NULL,
    source_ref  NVARCHAR(100)   NOT NULL,
    event       NVARCHAR(40)    NOT NULL,
    journal_id  BIGINT          NOT NULL CONSTRAINT fk_pl_journal REFERENCES acct.journal (id),
    CONSTRAINT uq_posting_link UNIQUE (source_type, source_ref, event)
);
GO

-- Posted journals are immutable (G §1 P2). Lines of a journal that is no longer a draft cannot change.
CREATE TRIGGER acct.trg_journal_line_immutable ON acct.journal_line
AFTER UPDATE, DELETE
AS
BEGIN
    IF EXISTS (SELECT 1 FROM deleted d JOIN acct.journal j ON j.id = d.journal_id WHERE j.status NOT IN ('DRAFT'))
        THROW 52000, 'Lines of a submitted or posted journal cannot be changed', 1;
END;
GO

-- A posted journal header may change only to record its reversal; nothing else.
CREATE TRIGGER acct.trg_journal_posted_immutable ON acct.journal
AFTER UPDATE, DELETE
AS
BEGIN
    IF EXISTS (SELECT 1 FROM deleted d WHERE d.status IN ('POSTED', 'REVERSED') AND NOT EXISTS (SELECT 1 FROM inserted))
        THROW 52001, 'Posted journals cannot be deleted', 1;
    IF EXISTS (
        SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
        WHERE d.status IN ('POSTED', 'REVERSED')
          AND NOT (d.status = 'POSTED' AND i.status = 'REVERSED' AND d.reversed_by_id IS NULL AND i.reversed_by_id IS NOT NULL
                   AND i.journal_no = d.journal_no AND i.total_debit = d.total_debit AND i.total_credit = d.total_credit
                   AND i.posting_date = d.posting_date AND i.period_id = d.period_id))
        THROW 52002, 'Posted journals are immutable; post a reversal instead', 1;
END;
GO

-- Permissions, roles and workflows for accounting (F §3 templates, PROP; CL-008, CL-016).
INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:coa:read', 'accounting', N'View the chart of accounts'),
    ('acct:coa:manage', 'accounting', N'Propose chart-of-accounts changes'),
    ('acct:coa:approve', 'accounting', N'Approve chart-of-accounts changes'),
    ('acct:period:read', 'accounting', N'View fiscal years and periods'),
    ('acct:period:manage', 'accounting', N'Create fiscal years; open, soft-close and hard-close periods; request reopening'),
    ('acct:period:reopen', 'accounting', N'Approve reopening a closed period'),
    ('acct:period:post_soft_closed', 'accounting', N'Post manual adjustments to a soft-closed period (G §9)'),
    ('acct:journal:read', 'accounting', N'View journals and ledgers'),
    ('acct:journal:create', 'accounting', N'Prepare journal entries and submit them for approval'),
    ('acct:journal:approve', 'accounting', N'Approve journal entries and reversals'),
    ('acct:journal:reverse', 'accounting', N'Request reversal of posted journals'),
    ('acct:report:read', 'accounting', N'Trial balance, general ledger and journal reports');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'ACCOUNTANT', N'Accountant', N'Prepares journals, requests reversals and COA changes, reads ledgers.', 1, 0),
    (NEWID(), 'CHIEF_ACCOUNTANT', N'Chief Accountant / Accounting Reviewer', N'Approves journals; manages periods.', 1, 0),
    (NEWID(), 'CONTROLLER', N'Controller / Finance Head', N'Approves COA changes and period reopening.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('ACCOUNTANT', 'acct:coa:read'), ('ACCOUNTANT', 'acct:coa:manage'), ('ACCOUNTANT', 'acct:period:read'),
    ('ACCOUNTANT', 'acct:journal:read'), ('ACCOUNTANT', 'acct:journal:create'), ('ACCOUNTANT', 'acct:journal:reverse'),
    ('ACCOUNTANT', 'acct:report:read'), ('ACCOUNTANT', 'imp:job:upload'), ('ACCOUNTANT', 'org:unit:read'),
    ('CHIEF_ACCOUNTANT', 'acct:coa:read'), ('CHIEF_ACCOUNTANT', 'acct:period:read'), ('CHIEF_ACCOUNTANT', 'acct:period:manage'),
    ('CHIEF_ACCOUNTANT', 'acct:period:post_soft_closed'),
    ('CHIEF_ACCOUNTANT', 'acct:journal:read'), ('CHIEF_ACCOUNTANT', 'acct:journal:approve'), ('CHIEF_ACCOUNTANT', 'acct:report:read'),
    ('CHIEF_ACCOUNTANT', 'org:unit:read'), ('CHIEF_ACCOUNTANT', 'wf:delegation:create'),
    ('CONTROLLER', 'acct:coa:read'), ('CONTROLLER', 'acct:coa:approve'), ('CONTROLLER', 'acct:period:read'),
    ('CONTROLLER', 'acct:period:reopen'), ('CONTROLLER', 'acct:journal:read'), ('CONTROLLER', 'acct:report:read'),
    ('CONTROLLER', 'org:unit:read'), ('CONTROLLER', 'wf:delegation:create'),
    ('AUDITOR', 'acct:coa:read'), ('AUDITOR', 'acct:period:read'), ('AUDITOR', 'acct:journal:read'), ('AUDITOR', 'acct:report:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_JOURNAL', N'Journal entry', N'Manual journal entries', 0),
    (NEWID(), 'ACCT_JOURNAL_REVERSAL', N'Journal reversal', N'Reversal of a posted journal', 0),
    (NEWID(), 'ACCT_COA_CHANGE', N'Chart of accounts change', N'New accounts and changes to accounts', 0),
    (NEWID(), 'ACCT_PERIOD_REOPEN', N'Period reopening', N'Reopening a soft- or hard-closed period', 0),
    (NEWID(), 'IMPORT_JOURNALS', N'Journal upload', N'Journals uploaded from Excel/CSV', 0),
    (NEWID(), 'IMPORT_ACCOUNTS', N'Chart of accounts upload', N'Accounts uploaded from Excel/CSV', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('ACCT_JOURNAL', 'ACCT_JOURNAL_REVERSAL', 'ACCT_COA_CHANGE', 'ACCT_PERIOD_REOPEN', 'IMPORT_JOURNALS', 'IMPORT_ACCOUNTS');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('ACCT_JOURNAL', N'Accounting review', 'acct:journal:approve'),
             ('ACCT_JOURNAL_REVERSAL', N'Accounting review', 'acct:journal:approve'),
             ('ACCT_COA_CHANGE', N'Controller approval', 'acct:coa:approve'),
             ('ACCT_PERIOD_REOPEN', N'Controller approval', 'acct:period:reopen'),
             ('IMPORT_JOURNALS', N'Accounting review', 'acct:journal:approve'),
             ('IMPORT_ACCOUNTS', N'Controller approval', 'acct:coa:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- Number of adjustment periods per fiscal year: a PCSO setting (TOR 5.1 requires at least 15 periods in total,
-- CL-012). Definition only; fiscal years cannot be created until a value is approved.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('accounting.adjustment-periods', N'Adjustment periods after the 12 monthly periods (12 + n must be at least 15, TOR 5.1)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
