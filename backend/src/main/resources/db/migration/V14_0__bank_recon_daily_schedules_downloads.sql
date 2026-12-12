-- Increment 120 (2026-12-11): bank reconciliation, TOR 18.1–18.4.
-- 18.1 / 18.4: a daily run over every bank account compares the checks issued, released (disbursed) and cleared by the
-- uploaded statements, keeps each account's outstanding checks list of the day, and reconciles the statement balance
-- with the books per account and fund. 18.2: investment account statements are uploaded after a checker approves them,
-- and each account has a schedule of the files the bank sends (daily or another user-defined schedule).
-- 18.3: bank transactions are downloaded for several accounts at once in PCSO's format (setting brec.download-format).

-- 1. Daily runs -----------------------------------------------------------------------------------------------------
CREATE TABLE brec.daily_run (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_brec_daily_run PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_brec_daily_run_public UNIQUE,
    run_date           DATE             NOT NULL, -- the business day reconciled
    run_kind           NVARCHAR(10)     NOT NULL CONSTRAINT ck_brec_dr_kind CHECK (run_kind IN ('SCHEDULED', 'ON_DEMAND')), -- the nightly job or a user
    run_by             BIGINT           NULL CONSTRAINT fk_brec_dr_user REFERENCES iam.fas_user (id), -- null for the nightly job
    run_at             DATETIME2(3)     NOT NULL, -- when it ran
    account_count      INT              NOT NULL, -- bank accounts covered (every open account; no limit)
    outstanding_count  INT              NOT NULL, -- outstanding checks of all accounts at the end of the day
    outstanding_total  DECIMAL(19,4)    NOT NULL, -- their total (each account in its own currency; peso accounts only)
    difference_count   INT              NOT NULL, -- accounts not reconciled (difference, no statement, file awaited or late)
    current_run        BIT              NOT NULL, -- the latest run of the day; earlier runs of the same day are kept
    reviewed_by        BIGINT           NULL CONSTRAINT fk_brec_dr_reviewer REFERENCES iam.fas_user (id), -- who reviewed it (brec:recon:review)
    reviewed_at        DATETIME2(3)     NULL, -- when
    review_note        NVARCHAR(1000)   NULL, -- the reviewer's remarks
    CONSTRAINT ck_brec_dr_review CHECK (reviewed_by IS NULL OR run_by IS NULL OR reviewed_by <> run_by)
);
CREATE UNIQUE INDEX uq_brec_dr_current ON brec.daily_run (run_date) WHERE current_run = 1;
CREATE INDEX ix_brec_dr_date ON brec.daily_run (run_date DESC, id DESC);

-- One bank account in a daily run: the day's checks issued, released and cleared, the outstanding list and the balances.
CREATE TABLE brec.daily_run_account (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_brec_daily_run_account PRIMARY KEY,
    run_id              BIGINT           NOT NULL CONSTRAINT fk_brec_dra_run REFERENCES brec.daily_run (id),
    bank_account_id     BIGINT           NOT NULL CONSTRAINT fk_brec_dra_bank REFERENCES cash.bank_account (id),
    fund_code           NVARCHAR(30)     NOT NULL, -- the account's fund
    currency            NVARCHAR(3)      NOT NULL, -- the account's currency (amounts below are in it)
    issued_count        INT              NOT NULL, -- checks dated that day (cancelled ones excluded)
    issued_amount       DECIMAL(19,4)    NOT NULL,
    released_count      INT              NOT NULL, -- checks released (disbursed) to payees that day
    released_amount     DECIMAL(19,4)    NOT NULL,
    cleared_count       INT              NOT NULL, -- checks cleared by statement lines dated that day
    cleared_amount      DECIMAL(19,4)    NOT NULL,
    outstanding_count   INT              NOT NULL, -- issued and not cleared at the end of the day
    outstanding_amount  DECIMAL(19,4)    NOT NULL,
    in_transit_amount   DECIMAL(19,4)    NOT NULL, -- deposits in transit at the end of the day
    statement_lines     INT              NOT NULL, -- statement lines dated that day
    unmatched_lines     INT              NOT NULL, -- of them, still unmatched
    statement_balance   DECIMAL(19,4)    NULL, -- the bank's balance on or before the day (null: no statement yet)
    statement_date      DATE             NULL, -- the date of that balance
    book_balance        DECIMAL(19,4)    NOT NULL, -- the general ledger balance of the account's cash account and fund
    adjusted_bank       DECIMAL(19,4)    NULL, -- bank balance - outstanding checks + deposits in transit
    adjusted_book       DECIMAL(19,4)    NOT NULL, -- book balance - unbooked bank debits + unbooked bank credits
    difference          DECIMAL(19,4)    NULL, -- adjusted bank - adjusted book
    expected_file       BIT              NOT NULL, -- whether the account's schedule expected a statement for the day
    status              NVARCHAR(14)     NOT NULL CONSTRAINT ck_brec_dra_status CHECK (status IN ('RECONCILED', 'DIFFERENCE', 'NO_STATEMENT', 'AWAITING_FILE', 'STATEMENT_LATE')),
    CONSTRAINT uq_brec_dra UNIQUE (run_id, bank_account_id)
);
CREATE INDEX ix_brec_dra_bank ON brec.daily_run_account (bank_account_id, run_id);

-- The daily list of outstanding checks (TOR 18.1): one row per check outstanding at the end of the day.
CREATE TABLE brec.daily_outstanding (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_brec_daily_outstanding PRIMARY KEY,
    run_account_id    BIGINT           NOT NULL CONSTRAINT fk_brec_do_account REFERENCES brec.daily_run_account (id),
    check_public_id   UNIQUEIDENTIFIER NOT NULL, -- the check (check management)
    check_no          NVARCHAR(20)     NOT NULL,
    check_date        DATE             NOT NULL,
    payee_name        NVARCHAR(300)    NOT NULL,
    amount            DECIMAL(19,4)    NOT NULL, -- in the account's currency
    check_status      NVARCHAR(20)     NOT NULL, -- prepared, released, stale pending ...
    days_outstanding  INT              NOT NULL -- days from the check date to the run date
);
CREATE INDEX ix_brec_do_account ON brec.daily_outstanding (run_account_id);
GO

-- 2. Statement schedules (TOR 18.2) --------------------------------------------------------------------------------
-- When the bank sends each account's data file: every business day, on chosen weekdays, or monthly on a day. One
-- person proposes, another approves; the latest approved version in force applies. A file not received by the grace
-- days after its date is flagged (daily run and alert).
CREATE TABLE brec.statement_schedule (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_brec_statement_schedule PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_brec_ss_public UNIQUE,
    bank_account_id   BIGINT           NOT NULL CONSTRAINT fk_brec_ss_bank REFERENCES cash.bank_account (id),
    file_kind         NVARCHAR(22)     NOT NULL CONSTRAINT ck_brec_ss_kind CHECK (file_kind IN ('BANK_STATEMENT', 'INVESTMENT_STATEMENT')), -- cash or investment account file
    frequency         NVARCHAR(8)      NOT NULL CONSTRAINT ck_brec_ss_freq CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    weekdays          NVARCHAR(40)     NULL, -- WEEKLY: e.g. MON,WED,FRI
    day_of_month      TINYINT          NULL CONSTRAINT ck_brec_ss_dom CHECK (day_of_month BETWEEN 1 AND 31), -- MONTHLY: the day (the month's last day when shorter)
    grace_days        TINYINT          NOT NULL CONSTRAINT ck_brec_ss_grace CHECK (grace_days BETWEEN 0 AND 30), -- business days allowed before the file is late
    effective_from    DATE             NOT NULL,
    active            BIT              NOT NULL, -- false: the account's files are no longer expected
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_brec_ss_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    reason            NVARCHAR(1000)   NOT NULL, -- why it is proposed
    proposed_by       BIGINT           NOT NULL CONSTRAINT fk_brec_ss_proposer REFERENCES iam.fas_user (id),
    proposed_at       DATETIME2(3)     NOT NULL,
    decided_by        BIGINT           NULL CONSTRAINT fk_brec_ss_decider REFERENCES iam.fas_user (id),
    decided_at        DATETIME2(3)     NULL,
    decision_reason   NVARCHAR(1000)   NULL,
    CONSTRAINT ck_brec_ss_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by),
    CONSTRAINT ck_brec_ss_shape CHECK ((frequency = 'WEEKLY' AND weekdays IS NOT NULL) OR (frequency = 'MONTHLY' AND day_of_month IS NOT NULL)
        OR frequency = 'DAILY')
);
CREATE INDEX ix_brec_ss_bank ON brec.statement_schedule (bank_account_id, file_kind, status, effective_from DESC);
CREATE UNIQUE INDEX uq_brec_ss_pending ON brec.statement_schedule (bank_account_id, file_kind) WHERE status = 'PENDING';
GO

-- 3. Investment account statements (TOR 18.2) -----------------------------------------------------------------------
-- The bank's (or custodian's) report of the placements held for an account, loaded after a checker approves the file,
-- and compared with the investments on file.
CREATE TABLE brec.investment_statement_line (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_brec_investment_line PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_brec_isl_public UNIQUE,
    bank_account_id    BIGINT           NOT NULL CONSTRAINT fk_brec_isl_bank REFERENCES cash.bank_account (id),
    statement_date     DATE             NOT NULL, -- the date the bank reports the holding as of
    bank_ref           NVARCHAR(100)    NOT NULL, -- the bank's unique reference of the line
    holding_reference  NVARCHAR(100)    NOT NULL, -- certificate or confirmation number of the placement
    instrument         NVARCHAR(200)    NULL, -- the bank's description (time deposit, T-bill ...)
    principal          DECIMAL(19,4)    NOT NULL, -- principal held
    accrued_interest   DECIMAL(19,4)    NOT NULL, -- interest accrued to the statement date
    interest_paid      DECIMAL(19,4)    NOT NULL, -- interest credited during the statement period
    annual_rate        DECIMAL(9,6)     NULL, -- % a year
    matures_on         DATE             NULL,
    import_job         NVARCHAR(40)     NOT NULL, -- the approved upload that loaded it
    investment_id      UNIQUEIDENTIFIER NULL, -- the investment on file it matched (cash management)
    compare_status     NVARCHAR(12)     NOT NULL CONSTRAINT ck_brec_isl_status CHECK (compare_status IN ('AGREES', 'DIFFERS', 'NOT_ON_FILE')),
    compare_note       NVARCHAR(1000)   NULL, -- what differs
    created_at         DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_brec_isl_ref UNIQUE (bank_account_id, bank_ref)
);
CREATE INDEX ix_brec_isl_bank ON brec.investment_statement_line (bank_account_id, statement_date DESC);
GO

-- 4. Permission, workflow and settings ---------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('brec:recon:review', 'bankreconciliation', N'Review the daily bank reconciliation and approve statement schedules (TOR 18.2, 18.4)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'brec:recon:review' FROM iam.role r WHERE r.code IN ('TREASURER', 'CHIEF_ACCOUNTANT');

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IMPORT_INVESTMENT_STATEMENT', N'Investment statement upload', N'Checker approval before an investment account statement is loaded (TOR 18.2)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V14_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'IMPORT_INVESTMENT_STATEMENT';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Checker approval', 'brec:recon:read'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'IMPORT_INVESTMENT_STATEMENT' AND v.version_no = 1;

-- PCSO's format for downloading bank transactions (not seeded; a placeholder is offered on the Settings screen).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('brec.download-format', N'PCSO''s required format for downloading bank transactions of several accounts (TOR 18.3): JSON with delimiter, dateFormat, header and the columns in order (field and title)', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
