-- Increment 76: journal entry, TOR 4.1-4.9.
-- 4.5: where a copied journal's lines came from (the whole entry or chosen line items of earlier journals).
-- 4.7: how an accrual's automatic reversal is cleared (posted on its date under the accrual's approval, or prepared
--      on its date and sent for approval), and a log of every run of the auto-reversal job on a due accrual.
-- 4.8: journal batches posted by system clients through the API go through the same import pipeline as uploaded
--      files, keyed by the client's idempotency key.
-- 4.9: prints of journals not yet approved are logged as draft copies (watermarked), apart from the official copies.

ALTER TABLE acct.journal ADD auto_reverse_mode NVARCHAR(12) NULL -- how the accrual's auto-reversal is cleared: AUTO_POST (approved with the accrual) or FOR_APPROVAL (sent for approval on its date)
    CONSTRAINT ck_journal_auto_reverse_mode CHECK (auto_reverse_mode IN ('AUTO_POST', 'FOR_APPROVAL'));
GO

-- Where the lines of a copied journal came from (TOR 4.5): one row for a whole entry copied, or one per line item copied.
CREATE TABLE acct.journal_copy_source (
    id                BIGINT IDENTITY NOT NULL CONSTRAINT pk_journal_copy_source PRIMARY KEY,
    journal_id        BIGINT       NOT NULL CONSTRAINT fk_jcs_journal REFERENCES acct.journal (id), -- the new draft
    line_no           INT          NULL,      -- the draft's line as copied; NULL when the whole entry was copied
    source_journal_id BIGINT       NOT NULL CONSTRAINT fk_jcs_source REFERENCES acct.journal (id), -- the journal copied from
    source_line_no    INT          NULL,      -- the line copied; NULL when the whole entry was copied
    copied_by         BIGINT       NOT NULL CONSTRAINT fk_jcs_user REFERENCES iam.fas_user (id), -- who copied it
    copied_at         DATETIME2(3) NOT NULL   -- when
);
CREATE INDEX ix_jcs_journal ON acct.journal_copy_source (journal_id);
CREATE INDEX ix_jcs_source ON acct.journal_copy_source (source_journal_id);
GO

-- Each run of the auto-reversal job on a due accrual (TOR 4.7): reversal posted, sent for approval, or failed (retried).
CREATE TABLE acct.auto_reversal_run (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_auto_reversal_run PRIMARY KEY,
    journal_id  BIGINT         NOT NULL CONSTRAINT fk_arr_journal REFERENCES acct.journal (id), -- the accrual
    due_on      DATE           NOT NULL,  -- its auto-reversal date
    run_at      DATETIME2(3)   NOT NULL,  -- when the job tried
    outcome     NVARCHAR(12)   NOT NULL CONSTRAINT ck_arr_outcome CHECK (outcome IN ('POSTED', 'SUBMITTED', 'FAILED')), -- what happened
    reversal_id BIGINT         NULL CONSTRAINT fk_arr_reversal REFERENCES acct.journal (id), -- the reversal journal made
    message     NVARCHAR(1000) NULL       -- why it failed
);
CREATE INDEX ix_arr_journal ON acct.auto_reversal_run (journal_id, run_at);
GO

ALTER TABLE imp.import_job ADD channel NVARCHAR(10) NOT NULL CONSTRAINT df_import_job_channel DEFAULT 'FILE' -- FILE (uploaded) or API (a batch posted by a system client, TOR 4.8)
    CONSTRAINT ck_import_job_channel CHECK (channel IN ('FILE', 'API'));
ALTER TABLE imp.import_job ADD idempotency_key NVARCHAR(100) NULL; -- the client's Idempotency-Key of an API batch: a replay returns the same job
GO
CREATE UNIQUE INDEX uq_import_job_idempotency ON imp.import_job (uploaded_by, idempotency_key) WHERE idempotency_key IS NOT NULL;
GO

ALTER TABLE doc.print_log ADD draft_copy BIT NOT NULL CONSTRAINT df_print_log_draft_copy DEFAULT 0; -- a watermarked copy of a document not yet approved; not counted as an original or reprint
GO
