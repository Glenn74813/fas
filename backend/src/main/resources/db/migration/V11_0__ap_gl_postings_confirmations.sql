-- Increment 90, A/P entries to the general ledger and printing of reports (TOR 14.1-14.3). The daily posting proof
-- records, per business day, the payables documents finalised that day, their journals, any document without a posted
-- journal, and the supplier-tagged AP ledger beside the general ledger movement of the same accounts, with the
-- accountant's review (14.1). Supplier confirmation letters state the balance per books with its open items, are
-- numbered, printed or e-mailed with a private online copy, and keep the supplier's reply and its follow-up (14.3).

-- 14.1: the daily posting proof of one business day. Run by the nightly job (run_by NULL) or by a user ("Run now");
-- reviewed by an accountant other than the person who ran it.
CREATE TABLE ap.daily_posting (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_daily_posting PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_daily_posting_public UNIQUE,
    business_date      DATE             NOT NULL CONSTRAINT uq_daily_posting_date UNIQUE, -- the business day proved
    documents          INT              NOT NULL,                -- payables documents finalised that day (vouchers, matched invoices, expense schedule months, checks, cash payments)
    journals           INT              NOT NULL,                -- posted journals of those documents
    missing_journals   INT              NOT NULL,                -- finalised documents without a posted journal
    amount_differences INT              NOT NULL,                -- vouchers whose journal credits the supplier with another amount than the voucher's net amount
    untagged_lines     INT              NOT NULL,                -- lines on payables accounts that name no supplier
    gl_debit           DECIMAL(19,4)    NOT NULL,                -- debits posted that day to the payables control and clearing accounts
    gl_credit          DECIMAL(19,4)    NOT NULL,                -- credits posted that day to the same accounts
    ap_ledger_total    DECIMAL(19,4)    NOT NULL,                -- net credit of the lines naming a supplier (the AP subsidiary ledger)
    gl_total           DECIMAL(19,4)    NOT NULL,                -- net credit of every line on those accounts (the general ledger)
    difference         DECIMAL(19,4)    NOT NULL,                -- gl_total - ap_ledger_total
    agrees             BIT              NOT NULL,                -- no difference, no missing journal and no amount difference
    review_required    BIT              NOT NULL,                -- 0 when the day had no payables document and no posting (nothing to review)
    runs               INT              NOT NULL,                -- how many times the day was run
    run_at             DATETIME2(3)     NOT NULL,                -- when it was last run
    run_by             BIGINT           NULL CONSTRAINT fk_dp_run_by REFERENCES iam.fas_user (id),       -- who ran it last; NULL = the nightly job
    reviewed_by        BIGINT           NULL CONSTRAINT fk_dp_reviewed_by REFERENCES iam.fas_user (id),  -- the accountant who reviewed it
    reviewed_at        DATETIME2(3)     NULL,                    -- when it was reviewed
    review_note        NVARCHAR(1000)   NULL,                    -- the reviewer's note (required when the day does not agree)
    row_version        BIGINT           NOT NULL,
    CONSTRAINT ck_dp_reviewer CHECK (reviewed_by IS NULL OR run_by IS NULL OR reviewed_by <> run_by),
    CONSTRAINT ck_dp_review_complete CHECK ((reviewed_by IS NULL AND reviewed_at IS NULL) OR (reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
GO

-- 14.1: the exceptions found by a daily posting proof: a document without a posted journal, a voucher whose journal
-- states another amount, or a payables-account line that names no supplier.
CREATE TABLE ap.daily_posting_item (
    id               BIGINT IDENTITY NOT NULL CONSTRAINT pk_daily_posting_item PRIMARY KEY,
    daily_posting_id BIGINT          NOT NULL CONSTRAINT fk_dpi_day REFERENCES ap.daily_posting (id), -- the day
    line_no          INT             NOT NULL,
    kind             NVARCHAR(20)    NOT NULL CONSTRAINT ck_dpi_kind CHECK (kind IN ('MISSING_JOURNAL', 'NOT_POSTED', 'AMOUNT_DIFFERENCE', 'UNTAGGED_LINE')), -- what was found
    document         NVARCHAR(200)   NULL,                       -- the source document, e.g. "Disbursement voucher DV-OPERATING-2026-00042"
    path             NVARCHAR(300)   NULL,                       -- the screen that opens it
    journal_no       NVARCHAR(60)    NULL,                       -- the journal concerned, when there is one
    account_code     NVARCHAR(50)    NULL,                       -- the account of an untagged line
    amount           DECIMAL(19,4)   NULL,                       -- the amount concerned
    detail           NVARCHAR(500)   NOT NULL,                   -- what is wrong, in words
    CONSTRAINT uq_dpi_line UNIQUE (daily_posting_id, line_no)
);
GO

-- 14.3: a numbered confirmation letter to a supplier: the balance per books as of a date (GL control accounts posted to
-- the supplier), its open items from the payables records and the reconciling difference; how it was e-mailed with its
-- private online link; the supplier's reply (agree, or their balance and explanation); and the follow-up of a difference.
CREATE TABLE ap.confirmation_letter (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_confirmation_letter PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_confirmation_letter_public UNIQUE,
    letter_no            NVARCHAR(60)     NOT NULL CONSTRAINT uq_confirmation_letter_no UNIQUE, -- from the AP_CONFIRMATION numbering series
    number_allocation_id UNIQUEIDENTIFIER NULL,                  -- the number's allocation (voided when the letter is cancelled)
    batch_ref            NVARCHAR(40)     NOT NULL,              -- letters prepared together share it
    supplier_id          BIGINT           NOT NULL CONSTRAINT fk_cl_supplier REFERENCES sup.supplier (id), -- the supplier or claimant
    supplier_code        NVARCHAR(30)     NOT NULL,              -- as on the letter
    supplier_name        NVARCHAR(300)    NOT NULL,              -- as on the letter (the details in force on the letter date)
    supplier_tin         NVARCHAR(30)     NULL,
    supplier_address     NVARCHAR(500)    NULL,
    email                NVARCHAR(254)    NULL,                  -- where the letter's link is e-mailed
    letter_date          DATE             NOT NULL,              -- the date of the letter
    as_of                DATE             NOT NULL,              -- the date of the balance confirmed
    balance_books        DECIMAL(19,4)    NOT NULL,              -- credit balance of the supplier's postings to the payables accounts as of as_of
    open_items_total     DECIMAL(19,4)    NOT NULL,              -- unpaid vouchers and unvouchered approved invoices as of as_of
    difference           DECIMAL(19,4)    NOT NULL,              -- balance_books - open_items_total (to reconcile)
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_cl_status CHECK (status IN ('PREPARED', 'SENT', 'REPLIED', 'CANCELLED')), -- SENT = e-mailed or printed and given out
    token                NVARCHAR(64)     NOT NULL CONSTRAINT uq_cl_token UNIQUE, -- the secret of the private online link
    email_status         NVARCHAR(10)     NOT NULL CONSTRAINT ck_cl_email_status CHECK (email_status IN ('NOT_SENT', 'PENDING', 'SENT', 'FAILED')),
    email_attempts       INT              NOT NULL,              -- e-mail attempts so far (kept)
    email_error          NVARCHAR(1000)   NULL,                  -- why the last attempt failed
    email_simulated      BIT              NOT NULL,              -- sent by the mail simulator of tests and the local portal
    sent_at              DATETIME2(3)     NULL,                  -- when it was first sent
    sent_by              BIGINT           NULL CONSTRAINT fk_cl_sent_by REFERENCES iam.fas_user (id),
    requests             INT              NOT NULL,              -- 1 after the first request, 2 after a second request
    last_request_at      DATETIME2(3)     NULL,                  -- when the last request (first or second) went out
    view_count           INT              NOT NULL,              -- how often the online copy was opened
    last_viewed_at       DATETIME2(3)     NULL,
    reply_result         NVARCHAR(10)     NULL CONSTRAINT ck_cl_reply CHECK (reply_result IN ('AGREED', 'DISPUTED')),
    reply_balance        DECIMAL(19,4)    NULL,                  -- the balance per the supplier's records (when disputed)
    reply_explanation    NVARCHAR(2000)   NULL,                  -- the supplier's explanation of the difference
    reply_reference      NVARCHAR(200)    NULL,                  -- the supplier's own reference, e.g. its statement of account no.
    reply_name           NVARCHAR(200)    NULL,                  -- who replied for the supplier
    reply_channel        NVARCHAR(10)     NULL CONSTRAINT ck_cl_channel CHECK (reply_channel IN ('ONLINE', 'EMAIL', 'MAIL', 'PHONE', 'IN_PERSON')),
    replied_at           DATETIME2(3)     NULL,                  -- when the reply was received
    reply_recorded_by    BIGINT           NULL CONSTRAINT fk_cl_reply_by REFERENCES iam.fas_user (id), -- the clerk who recorded it; NULL = the supplier online
    reply_recorded_at    DATETIME2(3)     NULL,
    resolution_note      NVARCHAR(2000)   NULL,                  -- how a difference was resolved
    resolved_by          BIGINT           NULL CONSTRAINT fk_cl_resolved_by REFERENCES iam.fas_user (id),
    resolved_at          DATETIME2(3)     NULL,
    cancel_reason        NVARCHAR(1000)   NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_cl_prepared_by REFERENCES iam.fas_user (id),
    prepared_at          DATETIME2(3)     NOT NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_cl_replied CHECK (status <> 'REPLIED' OR (reply_result IS NOT NULL AND replied_at IS NOT NULL AND reply_channel IS NOT NULL)),
    CONSTRAINT ck_cl_disputed CHECK (reply_result IS NULL OR reply_result = 'AGREED' OR reply_balance IS NOT NULL)
);
CREATE INDEX ix_cl_supplier ON ap.confirmation_letter (supplier_id, as_of);
CREATE INDEX ix_cl_status ON ap.confirmation_letter (status, letter_date);
GO

-- 14.3: the open items listed on a confirmation letter, as they stood when it was prepared.
CREATE TABLE ap.confirmation_item (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_confirmation_item PRIMARY KEY,
    letter_id   BIGINT          NOT NULL CONSTRAINT fk_ci_letter REFERENCES ap.confirmation_letter (id), -- the letter
    line_no     INT             NOT NULL,
    kind        NVARCHAR(10)    NOT NULL CONSTRAINT ck_ci_kind CHECK (kind IN ('VOUCHER', 'INVOICE')), -- unpaid voucher or unvouchered invoice
    doc_no      NVARCHAR(60)    NOT NULL,                        -- the voucher or invoice number
    doc_date    DATE            NOT NULL,
    due_date    DATE            NULL,                            -- the date plus the supplier's payment terms
    particulars NVARCHAR(1000)  NULL,
    amount      DECIMAL(19,4)   NOT NULL,
    path        NVARCHAR(300)   NULL,                            -- the screen that opens it
    CONSTRAINT uq_ci_line UNIQUE (letter_id, line_no)
);
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.daily-posting-review-days', N'Days after which a business day''s AP posting proof that is not yet reviewed is listed in the alert to payables (TOR 14.1); default 2',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ap.confirmation-second-request-days', N'Days after a supplier confirmation letter was sent without a reply before a second request is sent (TOR 14.3); default 30',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ap:ledger:review', 'accountspayable', N'Run and review the daily AP posting proof (AP ledger against the general ledger)'),
    ('ap:confirm:manage', 'accountspayable', N'Prepare, send and follow up supplier confirmation letters and record the suppliers'' replies');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('ACCOUNTANT', 'ap:ledger:review'), ('CHIEF_ACCOUNTANT', 'ap:ledger:review'),
             ('AP_CLERK', 'ap:confirm:manage'), ('ACCOUNTANT', 'ap:confirm:manage'), ('CHIEF_ACCOUNTANT', 'ap:confirm:manage')) AS p (role_code, code)
  ON p.role_code = r.code;
GO
