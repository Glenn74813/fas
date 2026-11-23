-- Bank reconciliation records (TOR 18, MP 6.3): a reconciliation as of a date is prepared, kept with its figures and
-- items, and approved by a reviewer who is not the preparer. Once approved it is completed: statement lines on or
-- before its date can no longer be unmatched, and the next one must be dated after it.
CREATE TABLE brec.reconciliation (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_reconciliation PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_reconciliation_public UNIQUE,
    bank_account_id      BIGINT           NOT NULL CONSTRAINT fk_rec_bank REFERENCES cash.bank_account (id),
    as_of                DATE             NOT NULL,
    bank_balance         DECIMAL(19,4)    NOT NULL,
    outstanding_checks   DECIMAL(19,4)    NOT NULL,
    deposits_in_transit  DECIMAL(19,4)    NOT NULL,
    adjusted_bank        DECIMAL(19,4)    NOT NULL,
    book_balance         DECIMAL(19,4)    NOT NULL,
    adjusted_book        DECIMAL(19,4)    NOT NULL,
    difference           DECIMAL(19,4)    NOT NULL,
    explanation          NVARCHAR(1000)   NULL,
    snapshot             NVARCHAR(MAX)    NOT NULL,       -- the reconciliation statement with its items, as prepared (JSON)
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_rec_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    CONSTRAINT ck_rec_explained CHECK (difference = 0 OR explanation IS NOT NULL)
);
CREATE UNIQUE INDEX uq_rec_pending ON brec.reconciliation (bank_account_id) WHERE status = 'PENDING';
CREATE INDEX ix_rec_history ON brec.reconciliation (bank_account_id, status, as_of);

-- Unmatching a line is recorded on it (who, when, why), so a correction is never silent.
ALTER TABLE brec.statement_line ADD unmatched_by BIGINT NULL, unmatched_at DATETIME2(3) NULL, unmatch_reason NVARCHAR(500) NULL;

INSERT INTO iam.permission (code, module, description) VALUES
    ('brec:recon:approve', 'bankreconciliation', N'Review and approve bank reconciliations prepared by someone else');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'brec:recon:approve' FROM iam.role r WHERE r.code IN ('CHIEF_ACCOUNTANT', 'TREASURER');

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BREC_RECON', N'Bank reconciliation', N'Bank reconciliation as of a date, reviewed before it is completed', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_8',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'BREC_RECON';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Reviewer approval', 'brec:recon:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'BREC_RECON' AND v.version_no = 1;
