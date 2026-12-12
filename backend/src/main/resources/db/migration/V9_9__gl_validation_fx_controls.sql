-- Increment 79, GL validation and foreign-exchange controls (TOR 2.1.1, 2.1.11, 2.1.12, 2.1.14, 2.1.16).
--
-- 1. Journals say whether they are regular, adjusting or closing entries (TOR 2.1.1): the year-end closing journal is
--    CLOSING; journals posted to an adjustment period, accruals with an auto-reversal date and the period-end
--    adjustments posted by the system (revaluation, depreciation, allocation, amortisation, valuations, bank
--    reconciliation adjustments) are ADJUSTING.
-- 2. Journal tags gain PAS 8 changes in accounting policy (applied retrospectively: they restate an earlier year, like
--    a prior-period error) and changes in accounting estimates (prospective: no year is restated).
-- 3. Currencies are added, activated and deactivated only once someone else approves the change (ACCT_FX_CURRENCY).
-- 4. Exchange rates carry their type (closing, average or transaction rate) and their variance from the previous
--    approved rate, checked against the approved tolerance; the allowed rate sources, the rate type each use takes,
--    the tolerance and the automatic reversal of revaluations are approved settings.
-- 5. A foreign-currency revaluation is prepared as a run (PENDING) and posted only when someone else approves it
--    (ACCT_FX_REVALUATION); an approved setting reverses it on the first day of the next period.
-- 6. A bank reconciliation adjustment is approved by someone else (BREC_ADJUSTMENT) and posted at that approval,
--    instead of becoming a journal draft that needs a second, separate journal approval.

-- 1. Entry kind of a journal.
ALTER TABLE acct.journal ADD entry_kind NVARCHAR(10) NOT NULL CONSTRAINT df_journal_entry_kind DEFAULT 'REGULAR'
    CONSTRAINT ck_journal_entry_kind CHECK (entry_kind IN ('REGULAR', 'ADJUSTING', 'CLOSING'));
GO

-- Existing journals: posted journals are immutable, so the guard is lifted for this one classification only.
DISABLE TRIGGER acct.trg_journal_posted_immutable ON acct.journal;
UPDATE acct.journal SET entry_kind = 'CLOSING'
WHERE id IN (SELECT closing_journal_id FROM acct.fiscal_year WHERE closing_journal_id IS NOT NULL)
   OR id IN (SELECT journal_id FROM acct.posting_link WHERE source_type = 'YEAR_END');
UPDATE j SET entry_kind = 'ADJUSTING'
FROM acct.journal j
WHERE j.entry_kind = 'REGULAR'
  AND (j.adjustment = 1 OR j.auto_reverse_on IS NOT NULL
       OR EXISTS (SELECT 1 FROM acct.posting_link p WHERE p.journal_id = j.id
                  AND (p.source_type IN ('FX_REVALUATION', 'ALLOCATION_RUN', 'DEPRECIATION', 'LEASE_MONTH', 'EXPENSE_SCHEDULE',
                                         'IMPAIRMENT_ALLOWANCE', 'IMPAIRMENT', 'INVESTMENT_VALUATION', 'INCOME_TAX', 'WRITE_DOWN',
                                         'BANK_RECON_ADJUSTMENT')
                       OR p.source_type LIKE 'PFRS[_]%')));
ENABLE TRIGGER acct.trg_journal_posted_immutable ON acct.journal;
CREATE INDEX ix_journal_entry_kind ON acct.journal (entry_kind, posting_date) WHERE entry_kind <> 'REGULAR';

-- 2. PAS 8 tags.
ALTER TABLE acct.journal_tag DROP CONSTRAINT ck_jtag_kind;
ALTER TABLE acct.journal_tag DROP CONSTRAINT ck_jtag_year;
GO
ALTER TABLE acct.journal_tag ALTER COLUMN kind NVARCHAR(30) NOT NULL;
GO
ALTER TABLE acct.journal_tag ADD CONSTRAINT ck_jtag_kind CHECK (kind IN ('PRIOR_PERIOD_ERROR', 'COA_AUDIT_ADJUSTMENT',
    'CHANGE_IN_ACCOUNTING_POLICY', 'CHANGE_IN_ESTIMATE'));
ALTER TABLE acct.journal_tag ADD CONSTRAINT ck_jtag_year CHECK (
    (kind IN ('PRIOR_PERIOD_ERROR', 'CHANGE_IN_ACCOUNTING_POLICY') AND restates_year IS NOT NULL)
    OR (kind IN ('COA_AUDIT_ADJUSTMENT', 'CHANGE_IN_ESTIMATE') AND restates_year IS NULL));
CREATE INDEX ix_jtag_kind ON acct.journal_tag (kind) INCLUDE (journal_id, restates_year);

-- 3. Currency changes for approval.
CREATE TABLE acct.currency_change (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_currency_change PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_currency_change_public UNIQUE,
    currency_code        NCHAR(3)         NOT NULL,
    change_type          NVARCHAR(10)     NOT NULL CONSTRAINT ck_cc_type CHECK (change_type IN ('ADD', 'ACTIVATE', 'DEACTIVATE')),
    name                 NVARCHAR(100)    NULL,             -- for ADD
    minor_units          TINYINT          NULL CONSTRAINT ck_cc_minor CHECK (minor_units BETWEEN 0 AND 4),
    reason               NVARCHAR(500)    NOT NULL,
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_cc_status CHECK (status IN ('PENDING', 'APPLIED', 'REJECTED', 'CANCELLED')),
    requested_by         BIGINT           NOT NULL CONSTRAINT fk_cc_requester REFERENCES iam.fas_user (id),
    requested_at         DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL CONSTRAINT fk_cc_decider REFERENCES iam.fas_user (id),
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    CONSTRAINT ck_cc_sod CHECK (decided_by IS NULL OR decided_by <> requested_by),
    CONSTRAINT ck_cc_add CHECK (change_type <> 'ADD' OR (name IS NOT NULL AND minor_units IS NOT NULL))
);
CREATE UNIQUE INDEX uq_cc_pending ON acct.currency_change (currency_code) WHERE status = 'PENDING';

-- 4. Rate type and variance of exchange rates.
ALTER TABLE acct.exchange_rate ADD
    rate_type     NVARCHAR(12)  NOT NULL CONSTRAINT df_er_rate_type DEFAULT 'TRANSACTION'
                  CONSTRAINT ck_er_rate_type CHECK (rate_type IN ('CLOSING', 'AVERAGE', 'TRANSACTION')),
    previous_rate DECIMAL(19,8) NULL,                       -- the approved rate before it, of the same currency and type
    variance_pct  DECIMAL(9,4)  NULL,                       -- its change from that rate, in percent
    variance_note NVARCHAR(300) NULL;                       -- the warning given when it is above the approved tolerance
GO
DROP INDEX uq_er_approved ON acct.exchange_rate;
DROP INDEX uq_er_pending ON acct.exchange_rate;
CREATE UNIQUE INDEX uq_er_approved ON acct.exchange_rate (currency_code, rate_type, rate_date) WHERE status = 'APPROVED';
CREATE UNIQUE INDEX uq_er_pending ON acct.exchange_rate (currency_code, rate_type, rate_date) WHERE status = 'PENDING';

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('acct.fx-rate-sources', N'Sources an exchange rate may come from, entered or uploaded (TOR 2.1.14): JSON array of names, e.g. ["BSP reference rate"]; empty means any source',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('acct.fx-rate-types', N'The rate type each use takes (PAS 21): JSON object, e.g. {"TRANSACTIONS":"TRANSACTION","REVALUATION":"CLOSING"}; types CLOSING, AVERAGE or TRANSACTION; a use left out takes the latest rate of any type',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('acct.fx-rate-tolerance', N'Change from the previous approved rate that is warned of, and above which a rate is refused, in percent: JSON, e.g. {"warnPercent":2,"refusePercent":10}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('acct.fx-revaluation-auto-reverse', N'Reverse an approved foreign-currency revaluation on the first day of the next period (true or false)',
     'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- 5. Revaluation runs.
CREATE TABLE acct.fx_revaluation_run (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fx_revaluation_run PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fxrev_public UNIQUE,
    as_of                DATE             NOT NULL,
    fund_code            NVARCHAR(30)     NULL,             -- null: every fund
    description          NVARCHAR(500)    NOT NULL,
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_fxrev_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'CANCELLED')),
    net_gain             DECIMAL(19,2)    NOT NULL,
    net_loss             DECIMAL(19,2)    NOT NULL,
    line_count           INT              NOT NULL,
    lines_json           NVARCHAR(MAX)    NOT NULL,         -- the lines as prepared, which the approval posts
    auto_reverse_on      DATE             NULL,             -- set at posting when the auto-reversal setting is on
    prepared_by          BIGINT           NULL CONSTRAINT fk_fxrev_preparer REFERENCES iam.fas_user (id),
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL CONSTRAINT fk_fxrev_decider REFERENCES iam.fas_user (id),
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    journal_id           BIGINT           NULL CONSTRAINT fk_fxrev_journal REFERENCES acct.journal (id),
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    CONSTRAINT ck_fxrev_sod CHECK (decided_by IS NULL OR prepared_by IS NULL OR decided_by <> prepared_by),
    CONSTRAINT ck_fxrev_posted CHECK (status <> 'POSTED' OR journal_id IS NOT NULL)
);
CREATE UNIQUE INDEX uq_fxrev_pending ON acct.fx_revaluation_run (as_of, fund_code) WHERE status = 'PENDING';

-- Revaluations posted before this change are kept as posted runs.
INSERT INTO acct.fx_revaluation_run (public_id, as_of, fund_code, description, status, net_gain, net_loss, line_count, lines_json,
                                     auto_reverse_on, prepared_by, prepared_at, decided_by, decided_at, decision_reason, journal_id)
SELECT NEWID(), j.posting_date, NULL, LEFT(j.description, 500), 'POSTED', 0, 0,
       (SELECT COUNT(*) FROM acct.journal_line l WHERE l.journal_id = j.id), N'[]', NULL, j.prepared_by, j.prepared_at, NULL,
       j.posted_at, N'Posted before revaluations needed a second approval', j.id
FROM acct.posting_link p JOIN acct.journal j ON j.id = p.journal_id
WHERE p.source_type = 'FX_REVALUATION';

-- 6. Bank reconciliation adjustments for approval.
CREATE TABLE brec.recon_adjustment (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_recon_adjustment PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_recon_adjustment_public UNIQUE,
    bank_account_id      BIGINT           NOT NULL CONSTRAINT fk_radj_bank REFERENCES cash.bank_account (id),
    posting_date         DATE             NOT NULL,
    description          NVARCHAR(500)    NOT NULL,
    total_amount         DECIMAL(19,4)    NOT NULL,         -- the statement amounts of the items, in the account's currency
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_radj_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'CANCELLED')),
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_radj_preparer REFERENCES iam.fas_user (id),
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL CONSTRAINT fk_radj_decider REFERENCES iam.fas_user (id),
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    journal_id           UNIQUEIDENTIFIER NULL,             -- the journal posted at approval
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    CONSTRAINT ck_radj_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by),
    CONSTRAINT ck_radj_posted CHECK (status <> 'POSTED' OR journal_id IS NOT NULL)
);

CREATE TABLE brec.recon_adjustment_item (
    adjustment_id     BIGINT        NOT NULL CONSTRAINT fk_radji_adjustment REFERENCES brec.recon_adjustment (id),
    line_no           INT           NOT NULL,
    statement_line_id BIGINT        NOT NULL CONSTRAINT fk_radji_line REFERENCES brec.statement_line (id),
    kind              NVARCHAR(12)  NOT NULL CONSTRAINT ck_radji_kind CHECK (kind IN ('BANK_CHARGE', 'INTEREST', 'ERROR')),
    account_code      NVARCHAR(50)  NOT NULL,
    amount            DECIMAL(19,4) NOT NULL CONSTRAINT ck_radji_amount CHECK (amount > 0),
    CONSTRAINT pk_recon_adjustment_item PRIMARY KEY (adjustment_id, line_no)
);
CREATE INDEX ix_radji_line ON brec.recon_adjustment_item (statement_line_id) INCLUDE (adjustment_id);

-- Permissions and workflows.
INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:fx:revaluation_approve', 'accounting', N'Approve a foreign-currency revaluation prepared by someone else, which posts it');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('CHIEF_ACCOUNTANT', 'acct:fx:revaluation_approve'), ('CONTROLLER', 'acct:fx:revaluation_approve')) AS p (role_code, code)
  ON p.role_code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_FX_CURRENCY', N'Currency change', N'A currency added, activated or deactivated for foreign-currency entries (TOR 2.1.14)', 0),
    (NEWID(), 'ACCT_FX_REVALUATION', N'Foreign-currency revaluation', N'The period-end revaluation of foreign-currency balances; posts on approval (TOR 2.1.14, 2.1.16)', 0),
    (NEWID(), 'BREC_ADJUSTMENT', N'Bank reconciliation adjustment', N'Bank charges, interest and bank errors found in a reconciliation; posts on approval (TOR 2.1.16)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_9',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('ACCT_FX_CURRENCY', 'ACCT_FX_REVALUATION', 'BREC_ADJUSTMENT');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('ACCT_FX_CURRENCY', N'Currency verification', 'acct:fx:approve'),
             ('ACCT_FX_REVALUATION', N'Revaluation review', 'acct:fx:revaluation_approve'),
             ('BREC_ADJUSTMENT', N'Accounting review', 'acct:journal:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
