-- Increment 66: posting integrity and the approval trail (TOR 1.5, 1.7, 1.8). A journal posted from a module carries
-- who prepared and who approved its source document, and when. A posting the ledger refuses (closed period, account
-- not in the chart or inactive, no posting rule) is kept in the posting exceptions log, written apart from the
-- refused transaction so it survives the rollback, until someone resolves it with a note. Bank reconciliation keeps
-- the adjusting journal it prepared for the bank's items not yet in the books. Approvals that kept only the approver
-- now keep the time too; billing adjustment notes keep their approver; sales lines keep who entered them.

-- 1. The source document's preparer and approver on journals posted from modules (TOR 1.7).
ALTER TABLE acct.journal ADD source_prepared_by BIGINT NULL CONSTRAINT fk_journal_src_preparer REFERENCES iam.fas_user (id);
ALTER TABLE acct.journal ADD source_prepared_at DATETIME2(3) NULL;
ALTER TABLE acct.journal ADD source_approved_by BIGINT NULL CONSTRAINT fk_journal_src_approver REFERENCES iam.fas_user (id);
ALTER TABLE acct.journal ADD source_approved_at DATETIME2(3) NULL;
GO

-- 2. Posting exceptions (TOR 1.5: all errors captured): the refused posting, the rule it broke and its details.
CREATE TABLE acct.posting_exception (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_posting_exception PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_posting_exception_public UNIQUE,
    occurred_at     DATETIME2(3)     NOT NULL,
    source_module   NVARCHAR(40)     NULL,
    source_type     NVARCHAR(60)     NULL,
    source_ref      NVARCHAR(100)    NULL,
    event           NVARCHAR(60)     NULL,
    posting_date    DATE             NULL,
    amount          DECIMAL(19, 4)   NULL,
    rule_code       NVARCHAR(60)     NOT NULL,       -- e.g. PERIOD_CLOSED, UNKNOWN_ACCOUNT, ACCOUNT_INACTIVE, NO_POSTING_RULE
    message         NVARCHAR(2000)   NOT NULL,
    details_json    NVARCHAR(MAX)    NULL,           -- the violations, the lines or the rule that was looked for
    transaction_ref NVARCHAR(100)    NULL,           -- the request's transaction ID in the transaction log
    user_id         BIGINT           NULL CONSTRAINT fk_posting_exception_user REFERENCES iam.fas_user (id),
    resolved        BIT              NOT NULL CONSTRAINT df_posting_exception_resolved DEFAULT 0,
    resolved_by     BIGINT           NULL CONSTRAINT fk_posting_exception_resolver REFERENCES iam.fas_user (id),
    resolved_at     DATETIME2(3)     NULL,
    resolution_note NVARCHAR(1000)   NULL,
    CONSTRAINT ck_posting_exception_resolved CHECK (resolved = 0 OR (resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND resolution_note IS NOT NULL))
);
CREATE INDEX ix_posting_exception_open ON acct.posting_exception (resolved, occurred_at);
GO

-- An exception is evidence: never deleted, and once recorded only its resolution is set.
CREATE TRIGGER acct.trg_posting_exception_kept ON acct.posting_exception
AFTER UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    IF NOT EXISTS (SELECT 1 FROM inserted) AND EXISTS (SELECT 1 FROM deleted)
        THROW 51066, 'Posting exceptions are kept: resolve one with a note, never delete it', 1;
    IF EXISTS (SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
               WHERE d.resolved = 1 OR i.rule_code <> d.rule_code OR i.message <> d.message OR i.occurred_at <> d.occurred_at
                  OR ISNULL(i.source_ref, '') <> ISNULL(d.source_ref, '') OR ISNULL(i.details_json, '') <> ISNULL(d.details_json, ''))
        THROW 51067, 'A posting exception is changed only by resolving it once', 1;
END;
GO

-- 3. Bank reconciliation: the adjusting journal prepared for a bank-side item (charge, interest, error).
ALTER TABLE brec.statement_line ADD adjusting_kind NVARCHAR(12) NULL
    CONSTRAINT ck_stmt_adjusting_kind CHECK (adjusting_kind IN ('BANK_CHARGE', 'INTEREST', 'ERROR'));
ALTER TABLE brec.statement_line ADD adjusting_account NVARCHAR(50) NULL;
ALTER TABLE brec.statement_line ADD adjusting_journal_id UNIQUEIDENTIFIER NULL;
GO
CREATE INDEX ix_stmt_adjusting_journal ON brec.statement_line (adjusting_journal_id) WHERE adjusting_journal_id IS NOT NULL;
GO

-- 4. Approval times where only the approver was kept (TOR 1.8). History is not backfilled: unknown stays NULL.
ALTER TABLE ar.impairment_allowance ADD decided_at DATETIME2(3) NULL;
ALTER TABLE inv.write_down ADD decided_at DATETIME2(3) NULL;
ALTER TABLE rpt.grant_award ADD approved_at DATETIME2(3) NULL;
ALTER TABLE rpt.grant_recognition ADD approved_at DATETIME2(3) NULL;
ALTER TABLE rpt.leave_accrual ADD approved_at DATETIME2(3) NULL;
ALTER TABLE rpt.income_tax ADD approved_at DATETIME2(3) NULL;
ALTER TABLE org.fund_request ADD decided_at DATETIME2(3) NULL;
ALTER TABLE bill.template ADD decided_at DATETIME2(3) NULL;
ALTER TABLE cash.investment ADD decided_at DATETIME2(3) NULL;
-- billing adjustment notes kept the decision time but not the approver
ALTER TABLE bill.adjustment_note ADD approved_by BIGINT NULL CONSTRAINT fk_adj_note_approver REFERENCES iam.fas_user (id);
-- sales lines kept no user: who entered or imported them, and when (created_at exists)
ALTER TABLE rev.sales_line ADD created_by BIGINT NULL CONSTRAINT fk_sales_line_creator REFERENCES iam.fas_user (id);
GO
