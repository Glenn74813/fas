-- Phase 3: bank reconciliation (TOR 18) and petty cash (TOR 17).

CREATE SCHEMA brec;
GO

-- Bank statement lines, uploaded through the import pipeline after a checker approves the file (TOR 18.2).
CREATE TABLE brec.statement_line (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_statement_line PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_statement_line_public UNIQUE,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_sl_bank REFERENCES cash.bank_account (id),
    txn_date        DATE             NOT NULL,
    description     NVARCHAR(500)    NULL,
    reference       NVARCHAR(60)     NULL,                 -- check number for check debits, bank reference otherwise
    debit           DECIMAL(19,4)    NOT NULL,             -- money out of the account
    credit          DECIMAL(19,4)    NOT NULL,             -- money into the account
    balance         DECIMAL(19,4)    NULL,                 -- running balance as printed by the bank
    bank_ref        NVARCHAR(100)    NOT NULL,             -- unique line key from the bank file (duplicate control)
    import_job      NVARCHAR(40)     NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_sl_status CHECK (status IN ('UNMATCHED', 'MATCHED')),
    match_kind      NVARCHAR(10)     NULL CONSTRAINT ck_sl_kind CHECK (match_kind IN ('CHECK', 'DEPOSIT', 'BOOKED')),
    match_ref       NVARCHAR(100)    NULL,
    match_note      NVARCHAR(1000)   NULL,
    matched_by      BIGINT           NULL,
    matched_at      DATETIME2(3)     NULL,
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_sl_amount CHECK ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0)),
    CONSTRAINT uq_sl_bank_ref UNIQUE (bank_account_id, bank_ref)
);
CREATE INDEX ix_sl_unmatched ON brec.statement_line (bank_account_id, status, txn_date);
GO

-- Clearing marks on the documents the bank has paid or credited.
ALTER TABLE chk.[check] ADD cleared_on DATE NULL, cleared_line UNIQUEIDENTIFIER NULL;
ALTER TABLE cash.deposit ADD cleared_on DATE NULL, cleared_line UNIQUEIDENTIFIER NULL;
GO

-- Petty cash funds on the imprest system (TOR 17).
CREATE TABLE cash.petty_cash_fund (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_petty_cash_fund PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcf_public UNIQUE,
    code               NVARCHAR(30)     NOT NULL CONSTRAINT uq_pcf_code UNIQUE,
    name               NVARCHAR(200)    NOT NULL,
    fund_code          NVARCHAR(30)     NOT NULL CONSTRAINT fk_pcf_fund REFERENCES org.fund (code),
    org_unit_id        BIGINT           NOT NULL CONSTRAINT fk_pcf_unit REFERENCES org.org_unit (id),
    custodian_id       BIGINT           NOT NULL CONSTRAINT fk_pcf_custodian REFERENCES iam.fas_user (id),
    payee_supplier_id  BIGINT           NOT NULL CONSTRAINT fk_pcf_payee REFERENCES sup.supplier (id),  -- the custodian as payee of replenishments
    gl_account_code    NVARCHAR(50)     NOT NULL,
    imprest_amount     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pcf_imprest CHECK (imprest_amount > 0),
    status             NVARCHAR(10)     NOT NULL CONSTRAINT ck_pcf_status CHECK (status IN ('ACTIVE', 'CLOSED')),
    created_by         BIGINT           NOT NULL,
    created_at         DATETIME2(3)     NOT NULL,
    row_version        BIGINT           NOT NULL
);

CREATE TABLE cash.petty_cash_voucher (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_petty_cash_voucher PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcv_public UNIQUE,
    pcv_no           NVARCHAR(60)     NOT NULL CONSTRAINT uq_pcv_no UNIQUE,     -- TOR 17.1
    number_allocation_id UNIQUEIDENTIFIER NOT NULL,
    fund_id          BIGINT           NOT NULL CONSTRAINT fk_pcv_fund REFERENCES cash.petty_cash_fund (id),
    pcv_date         DATE             NOT NULL,
    payee            NVARCHAR(300)    NOT NULL,
    purpose          NVARCHAR(1000)   NOT NULL,
    account_code     NVARCHAR(50)     NOT NULL,
    amount           DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pcv_amount CHECK (amount > 0),
    status           NVARCHAR(25)     NOT NULL CONSTRAINT ck_pcv_status CHECK (status IN
                         ('ISSUED', 'REPLENISHMENT_PENDING', 'REPLENISHED', 'CANCELLED')),
    replenishment_dv UNIQUEIDENTIFIER NULL,
    issued_by        BIGINT           NOT NULL,
    issued_at        DATETIME2(3)     NOT NULL,
    cancel_reason    NVARCHAR(1000)   NULL,
    row_version      BIGINT           NOT NULL
);
CREATE INDEX ix_pcv_fund ON cash.petty_cash_voucher (fund_id, status, pcv_date);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('brec:recon:read', 'bankreconciliation', N'View bank statements, outstanding items and reconciliations'),
    ('brec:recon:match', 'bankreconciliation', N'Match statement lines manually and upload bank statements'),
    ('cash:pcf:manage', 'cashmanagement', N'Set up petty cash funds'),
    ('cash:pcv:issue', 'cashmanagement', N'Issue petty cash vouchers and request replenishment (custodian)');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'BANK_RECONCILER', N'Bank Reconciler', N'Uploads bank statements and reconciles bank accounts.', 1, 0),
    (NEWID(), 'PETTY_CASH_CUSTODIAN', N'Petty Cash Custodian', N'Issues petty cash vouchers and requests replenishment.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('BANK_RECONCILER', 'brec:recon:read'), ('BANK_RECONCILER', 'brec:recon:match'), ('BANK_RECONCILER', 'imp:job:upload'),
    ('BANK_RECONCILER', 'cash:bank:read'), ('BANK_RECONCILER', 'chk:check:read'), ('BANK_RECONCILER', 'cash:report:read'),
    ('TREASURER', 'brec:recon:read'), ('TREASURER', 'cash:pcf:manage'), ('CHIEF_ACCOUNTANT', 'brec:recon:read'), ('AUDITOR', 'brec:recon:read'),
    ('PETTY_CASH_CUSTODIAN', 'cash:pcv:issue'), ('PETTY_CASH_CUSTODIAN', 'cash:report:read'), ('PETTY_CASH_CUSTODIAN', 'acct:coa:read'),
    ('PETTY_CASH_CUSTODIAN', 'ap:dv:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IMPORT_BANK_STATEMENT', N'Bank statement upload', N'Checker approval before a bank statement is loaded (TOR 18.2)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V3_2',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'IMPORT_BANK_STATEMENT';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Checker approval', 'brec:recon:read'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'IMPORT_BANK_STATEMENT' AND v.version_no = 1;
