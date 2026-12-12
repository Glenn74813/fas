-- Increment 86, collections and deposits (TOR 10.2.1-10.2.9).
-- 10.2.4: the cashier's session at the counter. It opens with the change fund (opening float) and closes with a cash
-- count by denomination; the count is compared with the cash the cashier should hold (float plus the cash of the
-- session's receipts not yet deposited) and any shortage or overage is stated with an explanation. One open session
-- per cashier; a closed session is not changed.
CREATE TABLE cash.cashier_session (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cashier_session PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cashier_session_public UNIQUE,
    cashier_id      BIGINT           NOT NULL CONSTRAINT fk_cashier_session_user REFERENCES iam.fas_user (id),
    session_date    DATE             NOT NULL, -- the business day it was opened
    opening_float   DECIMAL(19,4)    NOT NULL CONSTRAINT ck_cashier_session_float CHECK (opening_float >= 0), -- change fund received
    opened_how      NVARCHAR(10)     NOT NULL CONSTRAINT ck_cashier_session_how CHECK (opened_how IN ('MANUAL', 'AUTO')), -- AUTO: by the first receipt
    opened_at       DATETIME2(3)     NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_cashier_session_status CHECK (status IN ('OPEN', 'CLOSED')),
    closed_at       DATETIME2(3)     NULL,
    expected_cash   DECIMAL(19,4)    NULL, -- float plus undeposited cash of the session's receipts, at closing
    counted_cash    DECIMAL(19,4)    NULL, -- the denominations counted
    variance        DECIMAL(19,4)    NULL, -- counted less expected: negative is a shortage, positive an overage
    checks_on_hand  DECIMAL(19,4)    NULL, -- undeposited checks of the session's receipts, at closing
    check_count     INT              NULL,
    explanation     NVARCHAR(1000)   NULL, -- required when there is a variance
    variance_status NVARCHAR(20)     NULL CONSTRAINT ck_cashier_session_vstatus
        CHECK (variance_status IN ('PENDING_APPROVAL', 'POSTED', 'REJECTED', 'MANUAL')), -- the accounting of a shortage or overage: waiting for the supervisor, posted, refused, or to be recorded by hand (no receipts to place it)
    variance_fund_code   NVARCHAR(30) NULL, -- the fund the shortage or overage is charged to (that of the session's cash)
    variance_org_unit_id BIGINT       NULL, -- the collecting office it is charged to
    cash_variance_id     BIGINT       NULL CONSTRAINT fk_cashier_session_variance REFERENCES cash.cash_variance (id), -- the cash variance posted on the supervisor's approval
    CONSTRAINT ck_cashier_session_closed CHECK (status = 'OPEN' OR (closed_at IS NOT NULL AND counted_cash IS NOT NULL AND expected_cash IS NOT NULL))
);
CREATE UNIQUE INDEX ux_cashier_session_open ON cash.cashier_session (cashier_id) WHERE status = 'OPEN';
CREATE INDEX ix_cashier_session_date ON cash.cashier_session (session_date);
GO

-- The cash count at closing: pieces of each peso bill or coin.
CREATE TABLE cash.cashier_session_count (
    session_id   BIGINT        NOT NULL CONSTRAINT fk_cashier_count_session REFERENCES cash.cashier_session (id),
    denomination DECIMAL(19,4) NOT NULL CONSTRAINT ck_cashier_count_denomination CHECK (denomination > 0),
    pieces       INT           NOT NULL CONSTRAINT ck_cashier_count_pieces CHECK (pieces >= 0),
    CONSTRAINT pk_cashier_session_count PRIMARY KEY (session_id, denomination)
);
GO

-- 10.2.1, 10.2.4: the session a receipt was issued in, and the cash the payor handed over with the change given back.
-- 10.2.2: the bank account the receipt's collection is assigned to for deposit (an account of the receipt's fund).
ALTER TABLE cash.receipt ADD
    cashier_session_id BIGINT        NULL CONSTRAINT fk_receipt_cashier_session REFERENCES cash.cashier_session (id),
    cash_tendered      DECIMAL(19,4) NULL, -- cash handed over by the payor (at least the cash paid)
    change_given       DECIMAL(19,4) NULL, -- cash tendered less the cash paid
    bank_account_id    BIGINT        NULL CONSTRAINT fk_receipt_bank_account REFERENCES cash.bank_account (id);
GO
CREATE INDEX ix_receipt_session ON cash.receipt (cashier_session_id);
GO

-- 10.2.2: each assignment and reassignment of a receipt's depository bank account, with who, when and why (kept).
CREATE TABLE cash.receipt_bank_assignment (
    id                   BIGINT IDENTITY NOT NULL CONSTRAINT pk_receipt_bank_assignment PRIMARY KEY,
    receipt_id           BIGINT          NOT NULL CONSTRAINT fk_rba_receipt REFERENCES cash.receipt (id),
    from_bank_account_id BIGINT          NULL CONSTRAINT fk_rba_from REFERENCES cash.bank_account (id), -- empty for the first assignment
    to_bank_account_id   BIGINT          NOT NULL CONSTRAINT fk_rba_to REFERENCES cash.bank_account (id),
    reason               NVARCHAR(1000)  NULL, -- required for a reassignment
    assigned_by          BIGINT          NOT NULL CONSTRAINT fk_rba_user REFERENCES iam.fas_user (id),
    assigned_at          DATETIME2(3)    NOT NULL
);
CREATE INDEX ix_rba_receipt ON cash.receipt_bank_assignment (receipt_id);
GO

-- 10.2.6, 10.2.7: the bank's validation of the deposit slip (its machine validation or transaction reference and the
-- date the bank stamped), and the cash deposited by denomination as written on the slip.
ALTER TABLE cash.deposit ADD
    validation_ref NVARCHAR(60)  NULL,
    validated_on   DATE          NULL,
    validated_by   BIGINT        NULL CONSTRAINT fk_deposit_validated_by REFERENCES iam.fas_user (id),
    validated_at   DATETIME2(3)  NULL;
GO

-- The cash of a deposit slip by peso bill and coin (TOR 10.2.7): pieces of each denomination, adding up to the slip's cash.
CREATE TABLE cash.deposit_denomination (
    deposit_id   BIGINT        NOT NULL CONSTRAINT fk_deposit_denomination_deposit REFERENCES cash.deposit (id),
    denomination DECIMAL(19,4) NOT NULL CONSTRAINT ck_deposit_denomination CHECK (denomination > 0),
    pieces       INT           NOT NULL CONSTRAINT ck_deposit_denomination_pieces CHECK (pieces > 0),
    CONSTRAINT pk_deposit_denomination PRIMARY KEY (deposit_id, denomination)
);
GO

-- Kept records (TOR 1.13): closed sessions and their counts, assignments and slip denominations are not changed or deleted.
CREATE TRIGGER cash.trg_cashier_session_kept ON cash.cashier_session AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted d WHERE d.status = 'CLOSED') AND (UPDATE(status) OR UPDATE(cashier_id) OR UPDATE(session_date)
            OR UPDATE(opening_float) OR UPDATE(closed_at) OR UPDATE(expected_cash) OR UPDATE(counted_cash) OR UPDATE(variance) OR UPDATE(explanation)
            OR UPDATE(checks_on_hand) OR UPDATE(check_count) OR UPDATE(variance_fund_code) OR UPDATE(variance_org_unit_id))
        THROW 52861, 'A closed cashier session is kept as counted and cannot be changed or deleted (TOR 10.2.4)', 1;
    IF NOT EXISTS (SELECT 1 FROM inserted) AND EXISTS (SELECT 1 FROM deleted)
        THROW 52862, 'Cashier sessions are kept and cannot be deleted (TOR 1.13)', 1;
END;
GO

CREATE TRIGGER cash.trg_cashier_session_count_kept ON cash.cashier_session_count AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52863, 'A cash count is kept as counted and cannot be changed or deleted (TOR 10.2.4)', 1;
END;
GO

CREATE TRIGGER cash.trg_receipt_bank_assignment_kept ON cash.receipt_bank_assignment AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52864, 'Bank account assignments of receipts are kept and cannot be changed or deleted (TOR 10.2.2)', 1;
END;
GO

CREATE TRIGGER cash.trg_deposit_denomination_kept ON cash.deposit_denomination AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52865, 'The denominations of a deposit slip are kept and cannot be changed or deleted (TOR 10.2.7)', 1;
END;
GO

-- 10.2.1, 10.2.3: PCSO's collection rules: the natures of collection that get an Acknowledgment Receipt instead of an
-- invoice (non-sales collections, RA 11976 and RR 7-2024), when a check is stale, and whether postdated checks are
-- accepted. Until a value is approved: invoices only, checks stale after 180 days, postdated checks refused.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('cash.collection-rules', N'Collections at the counter: JSON {"acknowledgmentNatures": ["BID_SECURITY"], "staleCheckDays": 180, "acceptPostdatedChecks": false}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 10.2.4: a shortage or overage at the closing count is posted only when the cashier's supervisor approves it: a
-- shortage charged to the cashier as a receivable (posting rule COLLECTION / OFFICER_SHORTAGE), an overage to income or
-- a payable as PCSO maps COLLECTION / OVERAGE.
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CASH_COUNT_VARIANCE', N'Cash count shortage or overage', N'Posting the shortage or overage found at a cashier''s closing count', 0);
INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V10_6',
       SYSUTCDATETIME(), N'Baseline: approval by the cashier''s supervisor', 0
FROM wf.workflow_definition d WHERE d.document_type = 'CASH_COUNT_VARIANCE';
INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Supervisor approval', 'cash:variance:record'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'CASH_COUNT_VARIANCE' AND v.version_no = 1;
GO
