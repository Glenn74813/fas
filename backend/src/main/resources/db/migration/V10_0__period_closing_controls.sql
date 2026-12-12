-- Increment 80: closing, TOR 5.1-5.3.
-- 5.1: each adjustment period carries its purpose (e.g. year-end adjustments, COA audit adjustments after the Annual
--      Audit Report, closing entries), shown wherever the period is picked.
-- 5.2: a subledger (module) can be closed for a period while the general ledger stays open for adjustments (soft close
--      by module); every close is preceded by a closing checklist whose results, and any override with its reason, are
--      kept; who may override a failed item is a permission of its own.
-- 5.3: a document dated in a period that no longer accepts its posting is either refused or posted to the first open
--      period after it, as the approved setting says; each such move is recorded with its reason.

-- 5.1 Purpose of a period (adjustment periods).
ALTER TABLE acct.accounting_period ADD purpose NVARCHAR(200) NULL; -- what an adjustment period is for, e.g. COA audit adjustments after the AAR (TOR 5.1)
GO

-- 5.2 Soft close by module: while a row is live (reopened_at IS NULL) the module cannot post to the period.
CREATE TABLE acct.period_module_close (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_period_module_close PRIMARY KEY, -- surrogate key
    period_id     BIGINT          NOT NULL CONSTRAINT fk_pmc_period REFERENCES acct.accounting_period (id), -- the month closed for the module
    module        NVARCHAR(40)    NOT NULL,               -- the source module of the journals, e.g. accountspayable
    closed_by     BIGINT          NOT NULL CONSTRAINT fk_pmc_closer REFERENCES iam.fas_user (id), -- who closed the module
    closed_at     DATETIME2(3)    NOT NULL,               -- when it was closed
    reason        NVARCHAR(1000)  NOT NULL,               -- why it was closed
    reopened_by   BIGINT          NULL CONSTRAINT fk_pmc_reopener REFERENCES iam.fas_user (id), -- who reopened it (null while closed)
    reopened_at   DATETIME2(3)    NULL,                   -- when it was reopened
    reopen_reason NVARCHAR(1000)  NULL,                   -- why it was reopened
    CONSTRAINT ck_pmc_reopen CHECK ((reopened_at IS NULL AND reopened_by IS NULL) OR (reopened_at IS NOT NULL AND reopened_by IS NOT NULL AND reopen_reason IS NOT NULL))
);
CREATE UNIQUE INDEX uq_pmc_live ON acct.period_module_close (period_id, module) WHERE reopened_at IS NULL;
GO

-- 5.2 The closing checklist as it stood when a period was soft- or hard-closed (or a module closed), item by item.
CREATE TABLE acct.period_close_check (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_period_close_check PRIMARY KEY, -- surrogate key
    period_id       BIGINT          NOT NULL CONSTRAINT fk_pcc_period REFERENCES acct.accounting_period (id), -- the period closed
    close_action    NVARCHAR(20)    NOT NULL CONSTRAINT ck_pcc_action CHECK (close_action IN ('SOFT_CLOSED', 'HARD_CLOSED', 'MODULE_CLOSED')), -- the close the checklist was run for
    check_code      NVARCHAR(40)    NOT NULL,               -- the item, e.g. BANK_RECONCILED
    check_name      NVARCHAR(200)   NOT NULL,               -- what was checked, in words
    result          NVARCHAR(16)    NOT NULL CONSTRAINT ck_pcc_result CHECK (result IN ('PASS', 'FAIL', 'NOT_APPLICABLE', 'OVERRIDDEN')), -- met, not met, not applicable, or not met and overridden
    detail          NVARCHAR(2000)  NULL,                   -- what was found
    override_reason NVARCHAR(1000)  NULL,                   -- why the period was closed with the item not met
    checked_by      BIGINT          NOT NULL CONSTRAINT fk_pcc_user REFERENCES iam.fas_user (id), -- who closed the period
    checked_at      DATETIME2(3)    NOT NULL,               -- when
    CONSTRAINT ck_pcc_override CHECK (result <> 'OVERRIDDEN' OR override_reason IS NOT NULL)
);
CREATE INDEX ix_pcc_period ON acct.period_close_check (period_id, checked_at);
GO

-- 5.3 A posting moved out of a closed period: the document date stays, the posting date is the first open period's.
CREATE TABLE acct.posting_date_shift (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_posting_date_shift PRIMARY KEY, -- surrogate key
    journal_id    BIGINT          NOT NULL CONSTRAINT fk_pds_journal REFERENCES acct.journal (id), -- the journal posted
    source_module NVARCHAR(40)    NOT NULL,               -- the module that posted it
    original_date DATE            NOT NULL,              -- the posting date the module asked for
    posted_date   DATE            NOT NULL,              -- the first day of the open period it went to
    reason        NVARCHAR(1000)  NOT NULL,               -- why it moved (the closed period and the setting)
    shifted_at    DATETIME2(3)    NOT NULL,               -- when
    CONSTRAINT uq_pds_journal UNIQUE (journal_id),
    CONSTRAINT ck_pds_later CHECK (posted_date > original_date)
);
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('accounting.closed-period-posting', N'What happens when a module posts a document dated in a period that no longer accepts it (TOR 5.3): REFUSE (the document is refused) or NEXT_OPEN_PERIOD (it posts on the first day of the first open period after, with the reason recorded)',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:period:close_override', 'accounting', N'Close a period although an item of its closing checklist is not met, stating why (TOR 5.2)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('CHIEF_ACCOUNTANT', 'acct:period:close_override'), ('CONTROLLER', 'acct:period:close_override')) AS p (role_code, code)
  ON p.role_code = r.code;
