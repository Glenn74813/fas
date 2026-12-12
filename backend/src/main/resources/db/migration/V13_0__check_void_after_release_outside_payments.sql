-- Increment 110: the remaining gaps of the check life cycle (TOR 15.5, 15.10).
-- 1. TOR 15.10: a released check returned uncashed (to the cashier, or reported by the bank) is voided with the
--    treasurer's approval (CHK_RELEASED_VOID), by someone other than the requester. Its reversing JEV is generated on
--    tagging and held (chk.check_jev, event VOIDED); on approval it posts, the payable is reinstated and the voucher goes
--    back to awaiting payment. The check number stays voided. A check the bank has paid (cleared, or on a statement) is refused.
-- 2. TOR 15.5: the paid tag can be lifted (a voided released check), with who, when and why; the voucher's later payment
--    gets a new tag, so the tags of a voucher are its payment history.
-- 3. TOR 15.5: payments made outside FAS (ADA, auto-debit, bank-initiated debit) are tagged paid one voucher at a time,
--    by hand or from a bank statement debit line, with the bank reference and date, approved by another person
--    (CHK_OUTSIDE_PAY); the approval posts the payment (Dr the payable / Cr the bank) and tags the voucher paid.

-- 1. Void after release -----------------------------------------------------------------------------------------
ALTER TABLE chk.[check] DROP CONSTRAINT ck_check_cancel_kind;
GO
ALTER TABLE chk.[check] ADD CONSTRAINT ck_check_cancel_kind
    CHECK (cancel_kind IS NULL OR cancel_kind IN ('SPOILED', 'RETURNED', 'CANCELLED', 'VOIDED'));
GO

ALTER TABLE chk.check_jev DROP CONSTRAINT ck_cjev_event;
GO
ALTER TABLE chk.check_jev ADD CONSTRAINT ck_cjev_event CHECK (event IN ('STALE', 'LOST', 'CANCELLED', 'RETURNED', 'VOID', 'VOIDED'));
GO

CREATE TABLE chk.released_check_void (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_released_check_void PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_released_check_void_public UNIQUE,
    check_id        BIGINT           NOT NULL CONSTRAINT fk_rcv_check REFERENCES chk.[check] (id),
    source          NVARCHAR(10)     NOT NULL CONSTRAINT ck_rcv_source CHECK (source IN ('CASHIER', 'BANK')), -- returned to the cashier, or reported by the bank
    returned_on     DATE             NOT NULL,
    bank_ref        NVARCHAR(100)    NULL,
    reason          NVARCHAR(1000)   NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_rcv_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'RETURNED', 'WITHDRAWN')),
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_rcv_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_rcv_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    journal_id      UNIQUEIDENTIFIER NULL,
    CONSTRAINT ck_rcv_maker_checker CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_rcv_pending ON chk.released_check_void (check_id) WHERE status IN ('PENDING', 'APPROVED');
GO

-- 2. Paid tags that can be lifted -----------------------------------------------------------------------------------
ALTER TABLE chk.paid_tag DROP CONSTRAINT uq_paid_tag_dv;
GO
ALTER TABLE chk.paid_tag ADD
    lifted_by     BIGINT         NULL CONSTRAINT fk_pt_lifter REFERENCES iam.fas_user (id),
    lifted_at     DATETIME2(3)   NULL,
    lifted_reason NVARCHAR(1000) NULL;
GO
CREATE UNIQUE INDEX uq_paid_tag_dv_live ON chk.paid_tag (dv_id) WHERE lifted_at IS NULL;
GO

-- 3. Payments made outside FAS --------------------------------------------------------------------------------------
ALTER TABLE ap.disbursement_voucher DROP CONSTRAINT ck_dv_payment_method;
GO
ALTER TABLE ap.disbursement_voucher ADD CONSTRAINT ck_dv_payment_method
    CHECK (payment_method IN ('CHECK', 'CASH', 'ADA', 'AUTO_DEBIT', 'BANK_DEBIT'));
GO
-- times a paid voucher was reopened (its released check voided): its next payment moves the budget again
ALTER TABLE ap.disbursement_voucher ADD payment_reopened INT NOT NULL CONSTRAINT df_dv_payment_reopened DEFAULT 0;
GO

CREATE TABLE chk.outside_payment (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_outside_payment PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_outside_payment_public UNIQUE,
    dv_id             BIGINT           NOT NULL CONSTRAINT fk_op_dv REFERENCES ap.disbursement_voucher (id),
    bank_account_id   BIGINT           NOT NULL CONSTRAINT fk_op_bank REFERENCES cash.bank_account (id),
    method            NVARCHAR(10)     NOT NULL CONSTRAINT ck_op_method CHECK (method IN ('ADA', 'AUTO_DEBIT', 'BANK_DEBIT')),
    bank_ref          NVARCHAR(60)     NOT NULL,
    paid_on           DATE             NOT NULL,
    amount            DECIMAL(19,4)    NOT NULL,
    statement_line_id BIGINT           NULL CONSTRAINT fk_op_line REFERENCES brec.statement_line (id), -- the bank statement debit it was matched from
    note              NVARCHAR(1000)   NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_op_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'RETURNED', 'WITHDRAWN')),
    requested_by      BIGINT           NOT NULL CONSTRAINT fk_op_requester REFERENCES iam.fas_user (id),
    requested_at      DATETIME2(3)     NOT NULL,
    decided_by        BIGINT           NULL CONSTRAINT fk_op_decider REFERENCES iam.fas_user (id),
    decided_at        DATETIME2(3)     NULL,
    decision_reason   NVARCHAR(1000)   NULL,
    journal_id        UNIQUEIDENTIFIER NULL,
    journal_no        NVARCHAR(60)     NULL,
    CONSTRAINT ck_op_amount CHECK (amount > 0),
    CONSTRAINT ck_op_maker_checker CHECK (decided_by IS NULL OR decided_by <> requested_by),
    CONSTRAINT ck_op_posted CHECK (status <> 'APPROVED' OR journal_id IS NOT NULL)
);
-- a voucher is paid once, and a statement line pays one voucher
CREATE UNIQUE INDEX uq_op_dv_live ON chk.outside_payment (dv_id) WHERE status IN ('PENDING', 'APPROVED');
CREATE UNIQUE INDEX uq_op_line_live ON chk.outside_payment (statement_line_id) WHERE statement_line_id IS NOT NULL AND status IN ('PENDING', 'APPROVED');
CREATE INDEX ix_op_status ON chk.outside_payment (status, requested_at);
GO

-- 4. The two approvals ----------------------------------------------------------------------------------------------
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CHK_RELEASED_VOID', N'Void a released check', N'A released check returned uncashed is voided; its reversing JEV posts and the voucher awaits payment again (TOR 15.10)', 0),
    (NEWID(), 'CHK_OUTSIDE_PAY', N'Payment made outside FAS', N'A voucher paid by ADA, auto-debit or a bank-initiated debit is tagged paid and its payment posted (TOR 15.5)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V13_0',
       SYSUTCDATETIME(), N'Baseline: the treasurer''s approval, as for cancelling a check', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('CHK_RELEASED_VOID', 'CHK_OUTSIDE_PAY');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Treasurer approval', 'chk:check:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type IN ('CHK_RELEASED_VOID', 'CHK_OUTSIDE_PAY') AND v.version_no = 1;
GO
