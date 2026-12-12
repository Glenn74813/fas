-- Increment 75: chart of accounts, TOR 3.1-3.7.
-- 3.1/3.6: administrator-defined account segments (beyond the built-in fund, office and account), each with its own
--          approved, effective-dated list of values and account-segment combination rules; journal lines carry the
--          segment values and the ledger can be reported by them.
-- 3.5:     an account created in error and never used can be deleted only through an approved deletion request; the
--          database refuses any other delete of accounts and their versions, and keeps a copy of what was deleted.
-- 3.4/3.7: account versions are history: the database refuses rewriting them (only the current version's end date
--          may be set).

-- Segments of the accounting string defined by the administrator (e.g. program/activity/project, product line).
CREATE TABLE acct.coa_segment (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_coa_segment PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_coa_segment_public UNIQUE,
    code         NVARCHAR(30)     NOT NULL CONSTRAINT uq_coa_segment_code UNIQUE,
    name         NVARCHAR(200)    NOT NULL,
    description  NVARCHAR(1000)   NULL,
    seq          INT              NOT NULL,      -- position in the accounting string, after fund, office and account
    min_length   INT              NOT NULL,
    max_length   INT              NOT NULL,
    required     BIT              NOT NULL,      -- every line of an entered (manual or uploaded) journal needs a value
    valid_from   DATE             NOT NULL,
    valid_to     DATE             NULL,
    created_by   BIGINT           NOT NULL CONSTRAINT fk_coa_segment_by REFERENCES iam.fas_user (id),
    created_at   DATETIME2(3)     NOT NULL,
    approved_by  BIGINT           NOT NULL CONSTRAINT fk_coa_segment_approver REFERENCES iam.fas_user (id),
    approved_at  DATETIME2(3)     NOT NULL,
    CONSTRAINT ck_coa_segment_lengths CHECK (min_length >= 1 AND max_length <= 30 AND min_length <= max_length),
    CONSTRAINT ck_coa_segment_dates CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_coa_segment_sod CHECK (approved_by <> created_by)
);

-- The list of values a segment may take (TOR 3.6), each valid for a date range.
CREATE TABLE acct.coa_segment_value (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_coa_segment_value PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_coa_segment_value_public UNIQUE,
    segment_code  NVARCHAR(30)     NOT NULL CONSTRAINT fk_csv_segment REFERENCES acct.coa_segment (code),
    code          NVARCHAR(30)     NOT NULL,
    name          NVARCHAR(200)    NOT NULL,
    description   NVARCHAR(1000)   NULL,
    parent_code   NVARCHAR(30)     NULL,         -- a summary value of the same segment (e.g. a program over its projects)
    valid_from    DATE             NOT NULL,
    valid_to      DATE             NULL,
    created_by    BIGINT           NOT NULL CONSTRAINT fk_csv_by REFERENCES iam.fas_user (id),
    created_at    DATETIME2(3)     NOT NULL,
    approved_by   BIGINT           NOT NULL CONSTRAINT fk_csv_approver REFERENCES iam.fas_user (id),
    approved_at   DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_csv_code UNIQUE (segment_code, code),
    CONSTRAINT fk_csv_parent FOREIGN KEY (segment_code, parent_code) REFERENCES acct.coa_segment_value (segment_code, code),
    CONSTRAINT ck_csv_dates CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_csv_sod CHECK (approved_by <> created_by)
);

-- Account-segment combination rules: for an account (and every account below it), a segment is required, forbidden,
-- or restricted to some of its values. ENTERED rules bind manual and uploaded journals; ALL rules bind every journal.
CREATE TABLE acct.coa_segment_rule (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_coa_segment_rule PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_coa_segment_rule_public UNIQUE,
    account_id    BIGINT           NOT NULL CONSTRAINT fk_csr_account REFERENCES acct.account (id),
    segment_code  NVARCHAR(30)     NOT NULL CONSTRAINT fk_csr_segment REFERENCES acct.coa_segment (code),
    rule_type     NVARCHAR(10)     NOT NULL CONSTRAINT ck_csr_type CHECK (rule_type IN ('REQUIRED', 'FORBIDDEN', 'RESTRICTED')),
    applies_to    NVARCHAR(10)     NOT NULL CONSTRAINT ck_csr_applies CHECK (applies_to IN ('ENTERED', 'ALL')),
    valid_from    DATE             NOT NULL,
    valid_to      DATE             NULL,
    reason        NVARCHAR(500)    NOT NULL,
    created_by    BIGINT           NOT NULL CONSTRAINT fk_csr_by REFERENCES iam.fas_user (id),
    created_at    DATETIME2(3)     NOT NULL,
    approved_by   BIGINT           NOT NULL CONSTRAINT fk_csr_approver REFERENCES iam.fas_user (id),
    approved_at   DATETIME2(3)     NOT NULL,
    CONSTRAINT ck_csr_dates CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_csr_sod CHECK (approved_by <> created_by)
);
CREATE INDEX ix_csr_account ON acct.coa_segment_rule (account_id, segment_code) INCLUDE (rule_type, applies_to, valid_from, valid_to);

-- The values a RESTRICTED rule allows.
CREATE TABLE acct.coa_segment_rule_value (
    rule_id       BIGINT       NOT NULL CONSTRAINT fk_csrv_rule REFERENCES acct.coa_segment_rule (id),
    segment_code  NVARCHAR(30) NOT NULL,
    value_code    NVARCHAR(30) NOT NULL,
    CONSTRAINT pk_coa_segment_rule_value PRIMARY KEY (rule_id, value_code),
    CONSTRAINT fk_csrv_value FOREIGN KEY (segment_code, value_code) REFERENCES acct.coa_segment_value (segment_code, code)
);

-- Proposed segment, value and rule changes, applied only after another person's approval; before and after are kept.
CREATE TABLE acct.coa_segment_change (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_coa_segment_change PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_coa_segment_change_public UNIQUE,
    target          NVARCHAR(10)     NOT NULL CONSTRAINT ck_csc_target CHECK (target IN ('SEGMENT', 'VALUE', 'RULE')),
    action          NVARCHAR(10)     NOT NULL CONSTRAINT ck_csc_action CHECK (action IN ('CREATE', 'CHANGE', 'END')),
    subject         NVARCHAR(200)    NOT NULL,
    payload_json    NVARCHAR(MAX)    NOT NULL,
    before_json     NVARCHAR(MAX)    NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_csc_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_csc_by REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    reason          NVARCHAR(500)    NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_csc_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    CONSTRAINT ck_csc_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE INDEX ix_csc_status ON acct.coa_segment_change (status, requested_at);

-- Segment values on journal lines (fund, office and account stay on the line itself).
CREATE TABLE acct.journal_line_segment (
    journal_line_id BIGINT       NOT NULL CONSTRAINT fk_jls_line REFERENCES acct.journal_line (id) ON DELETE CASCADE,
    segment_code    NVARCHAR(30) NOT NULL,
    value_code      NVARCHAR(30) NOT NULL,
    CONSTRAINT pk_journal_line_segment PRIMARY KEY (journal_line_id, segment_code),
    CONSTRAINT fk_jls_value FOREIGN KEY (segment_code, value_code) REFERENCES acct.coa_segment_value (segment_code, code)
);
CREATE INDEX ix_jls_value ON acct.journal_line_segment (segment_code, value_code) INCLUDE (journal_line_id);

-- What was deleted, kept for good: the account, every version and the approved request (TOR 3.4, 3.5).
CREATE TABLE acct.account_deleted (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_account_deleted PRIMARY KEY,
    account_code   NVARCHAR(50)     NOT NULL,
    account_type   NVARCHAR(10)     NOT NULL,
    snapshot_json  NVARCHAR(MAX)    NOT NULL,
    change_id      BIGINT           NOT NULL CONSTRAINT fk_adel_change REFERENCES acct.account_change (id),
    requested_by   BIGINT           NOT NULL CONSTRAINT fk_adel_by REFERENCES iam.fas_user (id),
    approved_by    BIGINT           NOT NULL CONSTRAINT fk_adel_approver REFERENCES iam.fas_user (id),
    deleted_at     DATETIME2(3)     NOT NULL,
    CONSTRAINT ck_adel_sod CHECK (approved_by <> requested_by)
);
CREATE INDEX ix_adel_code ON acct.account_deleted (account_code);

ALTER TABLE acct.account_change DROP CONSTRAINT ck_ac_type;
ALTER TABLE acct.account_change ADD CONSTRAINT ck_ac_type CHECK (change_type IN ('CREATE', 'CHANGE', 'DELETE'));
GO

-- Accounts and their versions are deleted only by an approved deletion request: the service names the account in the
-- session context and has archived it first; anything else is refused.
CREATE TRIGGER acct.trg_account_delete_authorized ON acct.account AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted d
               WHERE ISNULL(CAST(SESSION_CONTEXT(N'fas.coa.delete') AS NVARCHAR(50)), N'') <> d.code
                  OR NOT EXISTS (SELECT 1 FROM acct.account_deleted x WHERE x.account_code = d.code))
        THROW 52010, 'Accounts can be deleted only through an approved deletion request (TOR 3.5)', 1;
END;
GO

CREATE TRIGGER acct.trg_account_version_history ON acct.account_version AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF NOT EXISTS (SELECT 1 FROM inserted)
    BEGIN
        IF EXISTS (SELECT 1 FROM deleted d
                   WHERE NOT EXISTS (SELECT 1 FROM acct.account a JOIN acct.account_deleted x ON x.account_code = a.code
                                     WHERE a.id = d.account_id
                                       AND a.code = ISNULL(CAST(SESSION_CONTEXT(N'fas.coa.delete') AS NVARCHAR(50)), N'')))
            THROW 52011, 'Account versions can be deleted only with their account, through an approved deletion request (TOR 3.5)', 1;
        RETURN;
    END;
    IF EXISTS (SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
               WHERE CAST(i.name AS VARBINARY(MAX)) <> CAST(d.name AS VARBINARY(MAX))
                  OR i.account_id <> d.account_id
                  OR ISNULL(i.parent_account_id, -1) <> ISNULL(d.parent_account_id, -1)
                  OR i.postable <> d.postable OR i.control_account <> d.control_account
                  OR ISNULL(i.subledger_type, N'') <> ISNULL(d.subledger_type, N'')
                  OR i.active <> d.active OR i.valid_from <> d.valid_from
                  OR CAST(i.change_reason AS VARBINARY(MAX)) <> CAST(d.change_reason AS VARBINARY(MAX))
                  OR (d.valid_to IS NOT NULL AND (i.valid_to IS NULL OR i.valid_to <> d.valid_to)))
        THROW 52012, 'Account versions are history: only the end date of the current version may be set (TOR 3.4, 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_account_change_kept ON acct.account_change AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52013, 'Chart of accounts change requests are kept (TOR 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_account_deleted_kept ON acct.account_deleted AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52014, 'The record of a deleted account is kept (TOR 3.4)', 1;
END;
GO

CREATE TRIGGER acct.trg_coa_segment_kept ON acct.coa_segment AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52015, 'Segments are ended, not deleted (TOR 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_coa_segment_value_kept ON acct.coa_segment_value AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52016, 'Segment values are ended, not deleted (TOR 3.6, 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_coa_segment_rule_kept ON acct.coa_segment_rule AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52017, 'Segment rules are ended, not deleted (TOR 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_coa_segment_rule_value_kept ON acct.coa_segment_rule_value AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52018, 'The values of a segment rule are kept (TOR 3.7)', 1;
END;
GO

CREATE TRIGGER acct.trg_coa_segment_change_kept ON acct.coa_segment_change AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52019, 'Segment change requests are kept (TOR 3.7)', 1;
END;
GO

-- Segment values of a submitted or posted journal's lines cannot change (as the lines themselves).
CREATE TRIGGER acct.trg_journal_line_segment_immutable ON acct.journal_line_segment AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted d JOIN acct.journal_line l ON l.id = d.journal_line_id
               JOIN acct.journal j ON j.id = l.journal_id WHERE j.status <> 'DRAFT')
        THROW 52020, 'Segment values of a submitted or posted journal cannot be changed', 1;
END;
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:coa:delete', 'accounting', N'Request deletion of an unused account created in error (approved by another person)'),
    ('acct:segment:manage', 'accounting', N'Propose account segments, their lists of values and account-segment rules');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CHIEF_ACCOUNTANT', 'acct:coa:delete'), ('CHIEF_ACCOUNTANT', 'acct:segment:manage')) m (code, p) ON m.code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_COA_SEGMENT', N'Account segment change', N'A new or changed account segment, segment value or account-segment rule (TOR 3.1, 3.6)', 0),
    (NEWID(), 'ACCT_COA_DELETE', N'Account deletion', N'Deletion of an unused account created in error (TOR 3.5)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_5',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('ACCT_COA_SEGMENT', 'ACCT_COA_DELETE');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Controller approval', 'acct:coa:approve'
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type IN ('ACCT_COA_SEGMENT', 'ACCT_COA_DELETE') AND v.version_no = 1;
