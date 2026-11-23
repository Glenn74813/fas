-- Foreign currency (TOR 1.14, 2.1.14, 10.1.13): currencies, exchange rates approved by someone other than the one who
-- entered them, journal lines carrying the foreign amount and the rate used, and period-end revaluation of
-- foreign-currency balances posting unrealized gains and losses to the accounts named by posting rules
-- (event FX_REVALUATION, roles UNREALIZED_GAIN and UNREALIZED_LOSS). The PHP amount stays the book amount.
CREATE TABLE acct.currency (
    code        NCHAR(3)       NOT NULL CONSTRAINT pk_currency PRIMARY KEY,
    name        NVARCHAR(100)  NOT NULL,
    minor_units TINYINT        NOT NULL CONSTRAINT ck_currency_minor CHECK (minor_units BETWEEN 0 AND 4),
    active      BIT            NOT NULL CONSTRAINT df_currency_active DEFAULT 1,
    created_at  DATETIME2(3)   NOT NULL,
    created_by  BIGINT         NULL
);

-- The functional currency (ISO 4217: two minor units).
INSERT INTO acct.currency (code, name, minor_units, active, created_at, created_by) VALUES
    ('PHP', N'Philippine peso', 2, 1, SYSUTCDATETIME(), NULL);

-- Rates are PHP per one unit of the currency. A rate is used only once APPROVED; a correction is a new rate that
-- replaces the approved one for the same date (the old one becomes SUPERSEDED; journals keep the rate they used).
CREATE TABLE acct.exchange_rate (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_exchange_rate PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_exchange_rate_public UNIQUE,
    currency_code   NCHAR(3)         NOT NULL CONSTRAINT fk_er_currency REFERENCES acct.currency (code),
    rate_date       DATE             NOT NULL,
    rate            DECIMAL(19,8)    NOT NULL CONSTRAINT ck_er_rate CHECK (rate > 0),
    source          NVARCHAR(200)    NOT NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_er_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'SUPERSEDED')),
    replaces_id     BIGINT           NULL CONSTRAINT fk_er_replaces REFERENCES acct.exchange_rate (id),
    prepared_by     BIGINT           NOT NULL,
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(500)    NULL,
    CONSTRAINT ck_er_not_php CHECK (currency_code <> 'PHP')
);
CREATE UNIQUE INDEX uq_er_approved ON acct.exchange_rate (currency_code, rate_date) WHERE status = 'APPROVED';
CREATE UNIQUE INDEX uq_er_pending ON acct.exchange_rate (currency_code, rate_date) WHERE status = 'PENDING';
CREATE INDEX ix_er_lookup ON acct.exchange_rate (currency_code, status, rate_date) INCLUDE (rate);

-- A line in a foreign currency keeps the foreign amount and the rate; debit/credit stay the PHP book amounts.
-- Revaluation lines carry the currency with zero foreign amounts (they change only the PHP carrying amount).
ALTER TABLE acct.journal_line ADD
    fc_currency NCHAR(3)      NULL CONSTRAINT fk_jl_fc_currency REFERENCES acct.currency (code),
    fc_debit    DECIMAL(19,4) NULL,
    fc_credit   DECIMAL(19,4) NULL,
    fx_rate     DECIMAL(19,8) NULL;
GO
ALTER TABLE acct.journal_line ADD CONSTRAINT ck_jl_fc CHECK (
    (fc_currency IS NULL AND fc_debit IS NULL AND fc_credit IS NULL AND fx_rate IS NULL)
    OR (fc_currency IS NOT NULL AND fc_debit >= 0 AND fc_credit >= 0 AND fx_rate > 0));
CREATE INDEX ix_jl_fc ON acct.journal_line (fc_currency, account_id) INCLUDE (journal_id, fund_code, org_unit_id, debit, credit, fc_debit, fc_credit)
    WHERE fc_currency IS NOT NULL;

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:fx:read', 'accounting', N'View currencies, exchange rates and foreign-currency balances'),
    ('acct:fx:maintain', 'accounting', N'Maintain currencies and enter exchange rates for approval'),
    ('acct:fx:approve', 'accounting', N'Approve or reject exchange rates entered by someone else'),
    ('acct:fx:revalue', 'accounting', N'Run the period-end revaluation of foreign-currency balances');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('ACCOUNTANT', 'acct:fx:read'), ('ACCOUNTANT', 'acct:fx:maintain'),
             ('CHIEF_ACCOUNTANT', 'acct:fx:read'), ('CHIEF_ACCOUNTANT', 'acct:fx:approve'), ('CHIEF_ACCOUNTANT', 'acct:fx:revalue'),
             ('CONTROLLER', 'acct:fx:read'), ('AUDITOR', 'acct:fx:read')) AS p (role_code, code)
  ON p.role_code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_FX_RATE', N'Exchange rate', N'Exchange rates entered for use in foreign-currency entries and revaluation', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_6',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'ACCT_FX_RATE';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Rate verification', 'acct:fx:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'ACCT_FX_RATE' AND v.version_no = 1;

-- Accounts kept in a foreign currency that are not revalued (non-monetary items carried at historical rates).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('acct.fx-revaluation-exclusions', N'Accounts not revalued at period end (non-monetary items at historical rates): JSON array of account codes, e.g. ["1-99"]; empty means all',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
