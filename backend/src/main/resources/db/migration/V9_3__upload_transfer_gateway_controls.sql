-- Increment 73: uploads, transfers and the payment gateway (TOR 1.19, 1.20, 1.21).
-- 1. Uploads: a hash total of the key fields on every upload, the uploader's declared figures, and the reconciliation
--    after commit (what was actually written, read back from the target tables, against the file's totals).
--    Updates of master data keep the values before the update. Bank statements carry their opening and closing
--    balances, checked against the lines and against the previous statement (continuity). Leave credits and the
--    gateway's settlement report are loaded through the upload pipeline.
-- 2. Fund transfers: limits per bank account, fund or for all accounts (per transaction, per day, accounts allowed
--    to receive, cut-off time), effective-dated and approved by another person; every refused attempt is logged.
-- 3. Payment gateway: refunds and the resolution of mismatched payments are approved by another person before anything
--    is sent or recorded; settlement reports are matched to payments and bank credits with fees posted; callbacks
--    are checked against an IP allow-list and a replay window (each nonce used once); rejected callbacks are kept.

-- 1. Uploads ---------------------------------------------------------------------------------------------------------
ALTER TABLE imp.import_job ADD
    declared_hash        DECIMAL(38,0)  NULL,   -- the uploader's hash total of the key fields, if stated
    hash_total           DECIMAL(38,0)  NULL,   -- the hash total of the key fields of the valid rows
    reconciliation       NVARCHAR(14)   NULL CONSTRAINT ck_imp_reconciliation CHECK (reconciliation IN ('MATCHED', 'MISMATCH', 'NOT_AVAILABLE')),
    reconciled_rows      INT            NULL,   -- records read back from the target tables after commit
    reconciled_total     DECIMAL(19,4)  NULL,   -- amount read back after commit (financial uploads)
    reconciliation_note  NVARCHAR(1000) NULL,
    reconciled_at        DATETIME2(3)   NULL,
    recon_resolved_by    BIGINT         NULL CONSTRAINT fk_imp_recon_resolver REFERENCES iam.fas_user (id),
    recon_resolved_at    DATETIME2(3)   NULL,
    recon_resolution     NVARCHAR(1000) NULL;

ALTER TABLE imp.import_row ADD
    change_kind  NVARCHAR(10)  NULL CONSTRAINT ck_impr_change CHECK (change_kind IN ('NEW', 'UPDATE')),
    before_json  NVARCHAR(MAX) NULL;   -- the record's values before the upload changed it (master-data updates)
GO

CREATE INDEX ix_imp_reconciliation ON imp.import_job (reconciliation) WHERE reconciliation = 'MISMATCH';

-- The last agent master upload that created or updated the agent (read back by the upload's reconciliation).
ALTER TABLE ar.agent ADD last_import_job NVARCHAR(40) NULL;
-- The upload a leave balance came from (leave credits are loaded only through the approved upload).
ALTER TABLE rpt.leave_balance ADD import_job NVARCHAR(40) NULL;
GO

-- One bank statement per bank account in an uploaded file: the opening and closing balances the bank printed, checked
-- against the lines (opening + credits - debits = closing, and every running balance) and against the closing balance
-- of the account's previous statement (continuity) before the upload can be submitted (TOR 1.19, 18.2).
CREATE TABLE brec.bank_statement (
    id                    BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bank_statement PRIMARY KEY,
    public_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bank_statement_public UNIQUE,
    bank_account_id       BIGINT           NOT NULL CONSTRAINT fk_bstmt_bank REFERENCES cash.bank_account (id),
    import_job            NVARCHAR(40)     NOT NULL,
    period_from           DATE             NOT NULL,
    period_to             DATE             NOT NULL,
    opening_balance       DECIMAL(19,4)    NOT NULL,
    total_debits          DECIMAL(19,4)    NOT NULL,
    total_credits         DECIMAL(19,4)    NOT NULL,
    closing_balance       DECIMAL(19,4)    NOT NULL,
    line_count            INT              NOT NULL,
    previous_statement_id BIGINT           NULL CONSTRAINT fk_bstmt_previous REFERENCES brec.bank_statement (id),
    created_at            DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_bank_statement_job UNIQUE (bank_account_id, import_job),
    CONSTRAINT ck_bstmt_period CHECK (period_to >= period_from),
    CONSTRAINT ck_bstmt_balance CHECK (opening_balance + total_credits - total_debits = closing_balance)
);
CREATE INDEX ix_bstmt_account ON brec.bank_statement (bank_account_id, period_to);
GO

CREATE TRIGGER brec.trg_bank_statement_kept ON brec.bank_statement AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52730, 'Bank statements are kept as uploaded and cannot be changed (TOR 1.19)', 1;
END;
GO

-- 2. Fund transfer controls ------------------------------------------------------------------------------------------
-- Limits on transfers out of a bank account (or every account of a fund, or every account): the most per transfer
-- and per day, the accounts allowed to receive, and the cut-off time for same-day transfers. Proposed by the Treasurer,
-- in force from its date once another person approves it (CASH_TRANSFER_LIMIT); the latest approved one applies.
CREATE TABLE cash.transfer_limit (
    id                     BIGINT IDENTITY  NOT NULL CONSTRAINT pk_transfer_limit PRIMARY KEY,
    public_id              UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_transfer_limit_public UNIQUE,
    bank_account_id        BIGINT           NULL CONSTRAINT fk_tl_bank REFERENCES cash.bank_account (id),
    fund_code              NVARCHAR(30)     NULL CONSTRAINT fk_tl_fund REFERENCES org.fund (code),
    per_transaction_max    DECIMAL(19,4)    NULL CONSTRAINT ck_tl_per_txn CHECK (per_transaction_max > 0),
    daily_max              DECIMAL(19,4)    NULL CONSTRAINT ck_tl_daily CHECK (daily_max > 0),
    allowed_counterparties NVARCHAR(2000)   NULL,   -- comma-separated codes of the bank accounts allowed to receive; NULL = any
    cutoff_time            TIME(0)          NULL,   -- Manila time after which a transfer dated today is refused
    effective_from         DATE             NOT NULL,
    status                 NVARCHAR(20)     NOT NULL CONSTRAINT ck_tl_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    reason                 NVARCHAR(1000)   NOT NULL,
    proposed_by            BIGINT           NOT NULL CONSTRAINT fk_tl_proposer REFERENCES iam.fas_user (id),
    proposed_at            DATETIME2(3)     NOT NULL,
    decided_by             BIGINT           NULL CONSTRAINT fk_tl_decider REFERENCES iam.fas_user (id),
    decided_at             DATETIME2(3)     NULL,
    decision_reason        NVARCHAR(1000)   NULL,
    row_version            BIGINT           NOT NULL,
    CONSTRAINT ck_tl_scope CHECK (bank_account_id IS NULL OR fund_code IS NULL),
    CONSTRAINT ck_tl_some CHECK (per_transaction_max IS NOT NULL OR daily_max IS NOT NULL OR allowed_counterparties IS NOT NULL OR cutoff_time IS NOT NULL),
    CONSTRAINT ck_tl_daily_vs_txn CHECK (daily_max IS NULL OR per_transaction_max IS NULL OR daily_max >= per_transaction_max),
    CONSTRAINT ck_tl_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
CREATE INDEX ix_tl_lookup ON cash.transfer_limit (status, effective_from) INCLUDE (bank_account_id, fund_code);
CREATE UNIQUE INDEX uq_tl_pending_account ON cash.transfer_limit (bank_account_id) WHERE status = 'PENDING_APPROVAL' AND bank_account_id IS NOT NULL;
CREATE UNIQUE INDEX uq_tl_pending_fund ON cash.transfer_limit (fund_code) WHERE status = 'PENDING_APPROVAL' AND fund_code IS NOT NULL;

-- Every transfer attempt that was refused (a limit breached, a closed or same account, a validation rule): the rule,
-- the values, who and when; written in its own transaction so it survives the refusal. Resolved with a note.
CREATE TABLE cash.transfer_exception (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_transfer_exception PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_transfer_exception_public UNIQUE,
    occurred_at     DATETIME2(3)     NOT NULL,
    transfer_kind   NVARCHAR(20)     NOT NULL CONSTRAINT ck_tx_kind CHECK (transfer_kind IN ('FUND_TRANSFER', 'ALLOCATED_TRANSFER')),
    rule_code       NVARCHAR(60)     NOT NULL,
    message         NVARCHAR(2000)   NOT NULL,
    from_account_id BIGINT           NULL CONSTRAINT fk_tx_from REFERENCES cash.bank_account (id),
    to_account_id   BIGINT           NULL CONSTRAINT fk_tx_to REFERENCES cash.bank_account (id),
    amount          DECIMAL(19,4)    NULL,
    transfer_date   DATE             NULL,
    limit_id        BIGINT           NULL CONSTRAINT fk_tx_limit REFERENCES cash.transfer_limit (id),
    details_json    NVARCHAR(MAX)    NULL,
    user_id         BIGINT           NULL CONSTRAINT fk_tx_user REFERENCES iam.fas_user (id),
    transaction_ref NVARCHAR(100)    NULL,
    resolved        BIT              NOT NULL CONSTRAINT df_tx_resolved DEFAULT 0,
    resolved_by     BIGINT           NULL CONSTRAINT fk_tx_resolver REFERENCES iam.fas_user (id),
    resolved_at     DATETIME2(3)     NULL,
    resolution_note NVARCHAR(1000)   NULL
);
CREATE INDEX ix_tx_occurred ON cash.transfer_exception (resolved, occurred_at);
GO

CREATE TRIGGER cash.trg_transfer_exception_kept ON cash.transfer_exception AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52731, 'The transfer exception log is kept (TOR 1.20); resolve an entry with a note instead', 1;
END;
GO

CREATE TRIGGER cash.trg_transfer_limit_kept ON cash.transfer_limit AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52732, 'Transfer limits are kept with their history (TOR 1.20)', 1;
END;
GO

-- 3. Payment gateway ---------------------------------------------------------------------------------------------------
ALTER TABLE bill.payment_intent DROP CONSTRAINT ck_intent_status;
ALTER TABLE bill.payment_intent ADD CONSTRAINT ck_intent_status
    CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'EXPIRED', 'REFUNDED', 'MISMATCH', 'REVERSED', 'WRITTEN_OFF'));
ALTER TABLE bill.payment_intent ADD
    settled_on      DATE          NULL,   -- from the gateway's settlement report
    settled_fee     DECIMAL(19,4) NULL,
    settled_net     DECIMAL(19,4) NULL,
    settlement_job  NVARCHAR(40)  NULL,
    reversed_at     DATETIME2(3)  NULL,   -- a chargeback or reversal found by the polling job
    resolution      NVARCHAR(12)  NULL;   -- how a mismatch or reversal was resolved (ACCEPT, REFUND, WRITE_OFF, VOID)
GO

-- A refund, or the resolution of a mismatched or reversed online payment, requested by one person and carried out
-- only after another approves it (BILL_REFUND, BILL_GATEWAY_RESOLUTION): only then is the gateway called and the
-- outcome recorded and posted.
CREATE TABLE bill.gateway_action (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_gateway_action PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_gateway_action_public UNIQUE,
    intent_id       BIGINT           NOT NULL CONSTRAINT fk_ga_intent REFERENCES bill.payment_intent (id),
    action          NVARCHAR(12)     NOT NULL CONSTRAINT ck_ga_action CHECK (action IN ('REFUND', 'ACCEPT', 'WRITE_OFF', 'VOID')),
    reason          NVARCHAR(500)    NOT NULL,
    amount          DECIMAL(19,4)    NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_ga_status CHECK (status IN ('PENDING', 'DONE', 'REJECTED', 'WITHDRAWN')),
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_ga_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_ga_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    outcome         NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_ga_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_ga_pending ON bill.gateway_action (intent_id) WHERE status = 'PENDING';

-- The nonce of every accepted gateway callback: a callback whose nonce was seen before is a replay and is refused.
CREATE TABLE bill.gateway_callback_nonce (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_gateway_callback_nonce PRIMARY KEY,
    gateway     NVARCHAR(30)    NOT NULL,
    nonce       NVARCHAR(100)   NOT NULL,
    sent_at     DATETIME2(3)    NOT NULL,
    received_at DATETIME2(3)    NOT NULL,
    CONSTRAINT uq_gcn_nonce UNIQUE (gateway, nonce)
);

-- Callbacks refused: an address not on the gateway's allow-list, a bad signature, a timestamp outside the replay window,
-- or a nonce used before. The body itself is never kept (only its SHA-256), so no payment data is stored.
CREATE TABLE bill.gateway_callback_rejection (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_gateway_callback_rejection PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_gcr_public UNIQUE,
    gateway        NVARCHAR(30)     NOT NULL,
    remote_address NVARCHAR(60)     NULL,
    reason_code    NVARCHAR(30)     NOT NULL,
    reason         NVARCHAR(500)    NOT NULL,
    body_sha256    NCHAR(64)        NULL,
    received_at    DATETIME2(3)     NOT NULL
);
CREATE INDEX ix_gcr_received ON bill.gateway_callback_rejection (received_at);
GO

-- A payout of the gateway into a PCSO bank account, from its settlement report: the payments it settles, the fees
-- (MDR) withheld and the net credited; posted as Dr bank (net) and fees, Cr the gateway clearing account (payments
-- recorded) or the suspense account (payments not matched); matched to the bank statement's credit.
CREATE TABLE brec.gateway_payout (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_gateway_payout PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_gateway_payout_public UNIQUE,
    gateway           NVARCHAR(30)     NOT NULL,
    payout_ref        NVARCHAR(100)    NOT NULL,
    bank_account_id   BIGINT           NOT NULL CONSTRAINT fk_gp_bank REFERENCES cash.bank_account (id),
    settlement_date   DATE             NOT NULL,
    gross             DECIMAL(19,4)    NOT NULL,
    fee               DECIMAL(19,4)    NOT NULL,
    net               DECIMAL(19,4)    NOT NULL,
    row_count         INT              NOT NULL,
    import_job        NVARCHAR(40)     NOT NULL,
    journal_id        UNIQUEIDENTIFIER NULL,
    statement_line_id BIGINT           NULL CONSTRAINT fk_gp_line REFERENCES brec.statement_line (id),
    bank_matched_at   DATETIME2(3)     NULL,
    created_at        DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_gp_payout UNIQUE (gateway, payout_ref),
    CONSTRAINT ck_gp_net CHECK (net = gross - fee)
);
CREATE UNIQUE INDEX uq_gp_line ON brec.gateway_payout (statement_line_id) WHERE statement_line_id IS NOT NULL;

-- One payment in a gateway settlement report and how it matched the payment recorded in billing.
CREATE TABLE brec.gateway_settlement (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_gateway_settlement PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_gateway_settlement_public UNIQUE,
    import_job      NVARCHAR(40)     NOT NULL,
    payout_id       BIGINT           NOT NULL CONSTRAINT fk_gs_payout REFERENCES brec.gateway_payout (id),
    gateway         NVARCHAR(30)     NOT NULL,
    provider_ref    NVARCHAR(100)    NOT NULL,
    settlement_date DATE             NOT NULL,
    gross           DECIMAL(19,4)    NOT NULL,
    fee             DECIMAL(19,4)    NOT NULL,
    net             DECIMAL(19,4)    NOT NULL,
    intent_id       UNIQUEIDENTIFIER NULL,
    bill_no         NVARCHAR(60)     NULL,
    match_status    NVARCHAR(10)     NOT NULL CONSTRAINT ck_gs_match CHECK (match_status IN ('MATCHED', 'MISMATCH', 'UNMATCHED')),
    match_note      NVARCHAR(500)    NULL,
    resolved        BIT              NOT NULL CONSTRAINT df_gs_resolved DEFAULT 0,
    resolved_by     BIGINT           NULL CONSTRAINT fk_gs_resolver REFERENCES iam.fas_user (id),
    resolved_at     DATETIME2(3)     NULL,
    resolution_note NVARCHAR(1000)   NULL,
    created_at      DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_gs_ref UNIQUE (gateway, provider_ref),
    CONSTRAINT ck_gs_amounts CHECK (gross > 0 AND fee >= 0 AND net = gross - fee)
);
GO

CREATE TRIGGER brec.trg_gateway_settlement_kept ON brec.gateway_settlement AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52733, 'Gateway settlements are kept as reported (TOR 1.21)', 1;
END;
GO

CREATE TRIGGER brec.trg_gateway_payout_kept ON brec.gateway_payout AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52734, 'Gateway payouts are kept as reported (TOR 1.21)', 1;
END;
GO

-- 4. Permissions, roles and approvals ----------------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('cash:limit:manage', 'cashmanagement', N'Propose fund transfer limits (per transaction, per day, accounts allowed, cut-off)'),
    ('cash:limit:approve', 'cashmanagement', N'Approve fund transfer limits'),
    ('bill:gateway:approve', 'billing', N'Approve gateway refunds and the resolution of mismatched or reversed online payments');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('TREASURER', 'cash:limit:manage'), ('CONTROLLER', 'cash:limit:approve'), ('CONTROLLER', 'cash:report:read'),
    ('BILLING_SUPERVISOR', 'bill:gateway:approve'),
    ('CHIEF_ACCOUNTANT', 'imp:job:upload'), ('CONTROLLER', 'imp:job:read'), ('BILLING_SUPERVISOR', 'brec:recon:read'),
    ('BILLING_OFFICER', 'brec:recon:read')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CASH_TRANSFER_LIMIT', N'Fund transfer limit', N'Limits on transfers out of a bank account, a fund''s accounts or every account (TOR 1.20)', 0),
    (NEWID(), 'BILL_REFUND', N'Gateway refund', N'A refund of an online payment through the payment gateway, approved before the gateway is called (TOR 1.21)', 0),
    (NEWID(), 'BILL_GATEWAY_RESOLUTION', N'Online payment resolution', N'Accepting, writing off or voiding a mismatched or reversed online payment (TOR 1.21)', 0),
    (NEWID(), 'IMPORT_LEAVE_BALANCES', N'Leave credits upload', N'Employees'' leave credits from the HRIS, approved before they are loaded (PAS 19; TOR 1.19)', 0),
    (NEWID(), 'IMPORT_GATEWAY_SETTLEMENT', N'Gateway settlement upload', N'The payment gateway''s settlement (payout) report, approved before it is matched and posted (TOR 1.21)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_3',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('CASH_TRANSFER_LIMIT', 'BILL_REFUND', 'BILL_GATEWAY_RESOLUTION', 'IMPORT_LEAVE_BALANCES', 'IMPORT_GATEWAY_SETTLEMENT');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('CASH_TRANSFER_LIMIT', N'Finance Head approval', 'cash:limit:approve'),
             ('BILL_REFUND', N'Billing supervisor approval', 'bill:gateway:approve'),
             ('BILL_GATEWAY_RESOLUTION', N'Billing supervisor approval', 'bill:gateway:approve'),
             ('IMPORT_LEAVE_BALANCES', N'Controller approval', 'rpt:statement:approve'),
             ('IMPORT_GATEWAY_SETTLEMENT', N'Reconciliation review', 'brec:recon:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
GO

-- Amount bands for transfers of allocated collections, as for fund transfers (V9_2), proposed for PCSO's approval
-- from 1 January 2027 (CL-016). Demo values: the bands are PCSO's to set.
INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason, row_version)
SELECT NEWID(), d.id, (SELECT MAX(x.version_no) + 1 FROM wf.workflow_version x WHERE x.definition_id = d.id), '2027-01-01', 'PENDING_APPROVAL',
       SYSUTCDATETIME(), N'Amount bands proposed by migration V9_3 for PCSO''s approval (CL-016, TOR 1.20): demo amount bands and levels', 0
FROM wf.workflow_definition d
WHERE d.document_type = 'AR_REMITTANCE_TRANSFER';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission, min_amount, sla_hours, escalation_permission, reminder_percent)
SELECT v.id, s.step_no, s.step_name, s.permission, s.min_amount, s.sla_hours, s.escalation, s.reminder
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES
    ('AR_REMITTANCE_TRANSFER', 1, N'Treasurer approval', 'ar:transfer:approve', NULL, 8, 'wf:level:finance-head', 75),
    ('AR_REMITTANCE_TRANSFER', 2, N'Finance Head approval', 'wf:level:finance-head', 10000000.00, 8, 'wf:level:gm', 75),
    ('AR_REMITTANCE_TRANSFER', 3, N'General Manager approval', 'wf:level:gm', 100000000.00, 16, NULL, 75)
) AS s (document_type, step_no, step_name, permission, min_amount, sla_hours, escalation, reminder)
  ON s.document_type = d.document_type
WHERE v.status = 'PENDING_APPROVAL' AND v.effective_from = '2027-01-01' AND v.proposed_by IS NULL;
