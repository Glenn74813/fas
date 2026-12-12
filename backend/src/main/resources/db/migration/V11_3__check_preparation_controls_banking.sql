-- Increment 93: check preparation, controls and banking (TOR 15.9, 15.11, 15.13-15.15, 15.18, 15.19).
--
-- 15.9  Manual (hand-written) checks: a request for a manual check on an approved voucher is approved level by level
--       (workflow CHK_MANUAL, amount bands) by people other than the requester; only then is the check drawn.
-- 15.11 Check assignment rules: approved, effective-dated rules pick the bank account (and with it the cash-in-bank GL
--       account and the booklet) from the voucher's fund, payee group, kind of claim, office, currency and amount.
-- 15.13 Funds hard stop: every refusal for insufficient funds is kept (who, when, the balance, earmarks, available).
-- 15.14 Positive pay files per bank account, in the bank's layout, with the bank's acknowledgement and exceptions.
-- 15.15 Bank interface profiles: file layouts, delivery by download, API (outbox channel) or SFTP, statement layouts,
--       check stock and print alignment; approved by another person before use.
-- 15.18 Concurrent preparers: reservations of vouchers being prepared, durable batch keys, duplicate-check detection.
-- 15.19 Batches of checks with their selections and totals, print runs with alignment test prints, reprints approved.

-- 15.11: the rules that assign a voucher's check to a bank account. Each change is a new version of the rule (the
-- same rule code); the version in force on the check date is the latest approved one. Lower priority numbers win.
CREATE TABLE chk.assignment_rule (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_assignment_rule PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_assignment_rule_public UNIQUE,
    rule_code       NVARCHAR(30)     NOT NULL, -- stable code of the rule across its versions
    version_no      INT              NOT NULL, -- 1, 2, ... per rule code
    name            NVARCHAR(200)    NOT NULL, -- what the rule is for, shown on screen
    priority        INT              NOT NULL CONSTRAINT ck_chk_ar_priority CHECK (priority BETWEEN 1 AND 9999), -- lower first; the first matching rule wins
    fund_code       NVARCHAR(30)     NULL CONSTRAINT fk_chk_ar_fund REFERENCES org.fund (code), -- the voucher's fund; NULL = any
    payee_group     NVARCHAR(20)     NULL, -- the payee's account group (sup.account-groups), e.g. CLAIMANT; NULL = any
    claim_type      NVARCHAR(30)     NULL, -- the voucher's kind of claim (ap.claim-types); NULL = any
    org_unit_id     BIGINT           NULL CONSTRAINT fk_chk_ar_unit REFERENCES org.org_unit (id), -- the voucher's office; NULL = any
    currency_code   NVARCHAR(3)      NULL, -- PHP or the voucher's foreign currency; NULL = any
    min_amount      DECIMAL(19,4)    NULL, -- the net amount from (inclusive); NULL = no lower bound
    max_amount      DECIMAL(19,4)    NULL, -- the net amount up to (inclusive); NULL = no upper bound
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_chk_ar_bank REFERENCES cash.bank_account (id), -- the account the check is drawn on
    effective_from  DATE             NOT NULL, -- first check date the version applies to
    effective_to    DATE             NULL, -- last check date (NULL = open-ended)
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_ar_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')), -- only APPROVED applies
    reason          NVARCHAR(1000)   NOT NULL, -- why the rule or change is proposed
    proposed_by     BIGINT           NOT NULL CONSTRAINT fk_chk_ar_proposer REFERENCES iam.fas_user (id), -- who proposed it
    proposed_at     DATETIME2(3)     NOT NULL, -- when
    decided_by      BIGINT           NULL CONSTRAINT fk_chk_ar_decider REFERENCES iam.fas_user (id), -- who approved or rejected it
    decided_at      DATETIME2(3)     NULL, -- when
    decision_reason NVARCHAR(1000)   NULL, -- the approver's remarks
    row_version     BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT uq_chk_ar_version UNIQUE (rule_code, version_no),
    CONSTRAINT ck_chk_ar_amounts CHECK ((min_amount IS NULL OR min_amount >= 0) AND (max_amount IS NULL OR min_amount IS NULL OR max_amount >= min_amount)),
    CONSTRAINT ck_chk_ar_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_chk_ar_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
CREATE INDEX ix_chk_ar_status ON chk.assignment_rule (status, effective_from) INCLUDE (rule_code, version_no, priority);
GO

-- 15.15: a bank interface profile: how PCSO exchanges files with one bank for the accounts it lists. Each change is a
-- new version (same code); the latest approved version in force applies. The layouts are JSON (see BankInterfaces).
CREATE TABLE chk.bank_interface (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_bank_interface PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_bank_interface_public UNIQUE,
    code                 NVARCHAR(30)     NOT NULL, -- stable code of the profile across its versions
    version_no           INT              NOT NULL, -- 1, 2, ... per code
    name                 NVARCHAR(200)    NOT NULL, -- e.g. "Demo Bank positive pay (demo layout)"
    bank_name            NVARCHAR(200)    NOT NULL, -- the bank the profile is for
    spec_status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_chk_bi_spec CHECK (spec_status IN ('DEMO', 'BANK_APPROVED')), -- DEMO until the bank's own specification is loaded (CL-031, CL-062)
    spec_reference       NVARCHAR(300)    NULL, -- the bank's specification document and version the layouts follow
    positive_pay_enabled BIT              NOT NULL, -- whether positive pay files are produced for the accounts
    positive_pay_layout  NVARCHAR(MAX)    NULL, -- JSON layout of the positive pay file (CSV or fixed width)
    file_name_pattern    NVARCHAR(200)    NULL, -- e.g. PP_{ACCOUNT}_{DATE}_{SEQ}.csv
    delivery             NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_bi_delivery CHECK (delivery IN ('DOWNLOAD', 'API', 'SFTP')), -- how files reach the bank
    api_channel          NVARCHAR(100)    NULL, -- outbox channel (integration endpoint) for API delivery
    sftp_host            NVARCHAR(200)    NULL, -- SFTP host for SFTP delivery (placeholder until the bank onboards PCSO)
    sftp_path            NVARCHAR(300)    NULL, -- SFTP folder
    statement_layout     NVARCHAR(MAX)    NULL, -- JSON mapping of the bank's statement file to the FAS statement upload
    check_stock          NVARCHAR(200)    NULL, -- the check form used (pre-printed or blank MICR stock, CL-036)
    offset_top_mm        DECIMAL(5,1)     NOT NULL CONSTRAINT df_chk_bi_top DEFAULT 0, -- print alignment: move the check down (+) or up (-)
    offset_left_mm       DECIMAL(5,1)     NOT NULL CONSTRAINT df_chk_bi_left DEFAULT 0, -- print alignment: move the check right (+) or left (-)
    effective_from       DATE             NOT NULL, -- from when the version applies
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_bi_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')), -- only APPROVED applies
    reason               NVARCHAR(1000)   NOT NULL, -- why the profile or change is proposed
    proposed_by          BIGINT           NOT NULL CONSTRAINT fk_chk_bi_proposer REFERENCES iam.fas_user (id), -- who proposed it
    proposed_at          DATETIME2(3)     NOT NULL, -- when
    decided_by           BIGINT           NULL CONSTRAINT fk_chk_bi_decider REFERENCES iam.fas_user (id), -- who approved or rejected it
    decided_at           DATETIME2(3)     NULL, -- when
    decision_reason      NVARCHAR(1000)   NULL, -- the approver's remarks
    row_version          BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT uq_chk_bi_version UNIQUE (code, version_no),
    CONSTRAINT ck_chk_bi_offsets CHECK (offset_top_mm BETWEEN -50 AND 50 AND offset_left_mm BETWEEN -50 AND 50),
    CONSTRAINT ck_chk_bi_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);

-- The bank accounts a version of a bank interface profile covers.
CREATE TABLE chk.bank_interface_account (
    interface_id    BIGINT NOT NULL CONSTRAINT fk_chk_bia_interface REFERENCES chk.bank_interface (id), -- the profile version
    bank_account_id BIGINT NOT NULL CONSTRAINT fk_chk_bia_bank REFERENCES cash.bank_account (id), -- a PCSO account at that bank
    CONSTRAINT pk_chk_bank_interface_account PRIMARY KEY (interface_id, bank_account_id)
);
GO

-- 15.13: every attempt refused because the bank account's funds do not cover the check, kept in its own transaction.
CREATE TABLE chk.funds_refusal (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_funds_refusal PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_funds_refusal_public UNIQUE,
    occurred_at     DATETIME2(3)     NOT NULL, -- when it was refused
    stage           NVARCHAR(20)     NOT NULL, -- PREPARE, BATCH, MANUAL_REQUEST, MANUAL_APPROVAL, MANUAL_CHECK, REPLACEMENT or RELEASE
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_chk_fr_bank REFERENCES cash.bank_account (id), -- the account drawn on
    fund_code       NVARCHAR(30)     NOT NULL, -- the account's fund
    dv_id           BIGINT           NULL CONSTRAINT fk_chk_fr_dv REFERENCES ap.disbursement_voucher (id), -- the voucher paid, if any
    document_ref    NVARCHAR(100)    NULL, -- the voucher, check or request number
    currency_code   NVARCHAR(3)      NOT NULL, -- PHP or the account's currency
    amount          DECIMAL(19,4)    NOT NULL, -- what the check needed
    book_balance    DECIMAL(19,4)    NOT NULL, -- the account's balance per books at that moment
    earmarked       DECIMAL(19,4)    NOT NULL, -- set aside for pending transfers out and manual check requests
    available       DECIMAL(19,4)    NOT NULL, -- book balance less earmarks
    user_id         BIGINT           NULL CONSTRAINT fk_chk_fr_user REFERENCES iam.fas_user (id), -- who tried
    message         NVARCHAR(1000)   NOT NULL -- the message shown to the user
);
CREATE INDEX ix_chk_fr_time ON chk.funds_refusal (occurred_at) INCLUDE (bank_account_id, stage);
GO

-- 15.9: a request for a manual (hand-written) check on an approved voucher, approved level by level (CHK_MANUAL).
CREATE TABLE chk.manual_check_request (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_manual_check_request PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_mcr_public UNIQUE,
    request_no      NVARCHAR(30)     NOT NULL CONSTRAINT uq_chk_mcr_no UNIQUE, -- MC-yyyy-nnnnn
    dv_id           BIGINT           NOT NULL CONSTRAINT fk_chk_mcr_dv REFERENCES ap.disbursement_voucher (id), -- the approved voucher paid
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_chk_mcr_bank REFERENCES cash.bank_account (id), -- the account, chosen by the assignment rules where one applies
    rule_id         BIGINT           NULL CONSTRAINT fk_chk_mcr_rule REFERENCES chk.assignment_rule (id), -- the rule version that chose it
    amount          DECIMAL(19,4)    NOT NULL CONSTRAINT ck_chk_mcr_amount CHECK (amount > 0), -- the voucher's net amount
    check_date      DATE             NULL, -- the date to write on the check (NULL = the day it is drawn)
    ground          NVARCHAR(20)     NOT NULL CONSTRAINT ck_chk_mcr_ground CHECK (ground IN ('EMERGENCY', 'PRINTER_UNAVAILABLE', 'BANK_REQUIREMENT', 'OTHER')), -- why the check is written by hand
    reason          NVARCHAR(1000)   NOT NULL, -- the requester's explanation
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_mcr_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'DRAWN')), -- DRAWN once the check exists
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_chk_mcr_requester REFERENCES iam.fas_user (id), -- who asked
    requested_at    DATETIME2(3)     NOT NULL, -- when
    decided_by      BIGINT           NULL CONSTRAINT fk_chk_mcr_decider REFERENCES iam.fas_user (id), -- who took the last approval decision
    decided_at      DATETIME2(3)     NULL, -- when
    decision_reason NVARCHAR(1000)   NULL, -- the approver's remarks
    check_id        BIGINT           NULL CONSTRAINT fk_chk_mcr_check REFERENCES chk.[check] (id), -- the check drawn
    drawn_by        BIGINT           NULL CONSTRAINT fk_chk_mcr_drawer REFERENCES iam.fas_user (id), -- who drew the check after approval
    drawn_at        DATETIME2(3)     NULL, -- when
    row_version     BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT ck_chk_mcr_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
-- one open manual request per voucher
CREATE UNIQUE INDEX uq_chk_mcr_open ON chk.manual_check_request (dv_id) WHERE status IN ('PENDING', 'APPROVED');
CREATE SEQUENCE chk.manual_check_seq AS BIGINT START WITH 1; -- numbers of manual check requests
GO

-- 15.19: a batch of checks prepared together from a selection of approved vouchers.
CREATE TABLE chk.check_batch (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_check_batch PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_cb_public UNIQUE,
    batch_no     NVARCHAR(30)     NOT NULL CONSTRAINT uq_chk_cb_no UNIQUE, -- CB-yyyy-nnnnn
    request_key  NVARCHAR(100)    NOT NULL, -- the preparer's key for the request: a repeated request returns this batch (TOR 15.18)
    check_date   DATE             NOT NULL, -- the date of its checks
    selection    NVARCHAR(2000)   NULL, -- the filters the vouchers were selected with, as shown
    check_count  INT              NOT NULL, -- checks prepared
    total_amount DECIMAL(19,4)    NOT NULL, -- their total (pesos)
    prepared_by  BIGINT           NOT NULL CONSTRAINT fk_chk_cb_preparer REFERENCES iam.fas_user (id), -- who prepared it
    prepared_at  DATETIME2(3)     NOT NULL, -- when
    CONSTRAINT uq_chk_cb_key UNIQUE (prepared_by, request_key)
);
CREATE SEQUENCE chk.check_batch_seq AS BIGINT START WITH 1; -- numbers of check batches
GO

-- How each check came to be: alone, in a batch, as a manual check or as a replacement, with the assignment rule used.
CREATE TABLE chk.check_origin (
    check_id          BIGINT         NOT NULL CONSTRAINT pk_chk_check_origin PRIMARY KEY CONSTRAINT fk_chk_co_check REFERENCES chk.[check] (id), -- the check
    origin            NVARCHAR(12)   NOT NULL CONSTRAINT ck_chk_co_origin CHECK (origin IN ('SINGLE', 'BATCH', 'MANUAL', 'REPLACEMENT')), -- how it was drawn
    batch_id          BIGINT         NULL CONSTRAINT fk_chk_co_batch REFERENCES chk.check_batch (id), -- its batch
    manual_request_id BIGINT         NULL CONSTRAINT fk_chk_co_manual REFERENCES chk.manual_check_request (id), -- its manual check request
    rule_id           BIGINT         NULL CONSTRAINT fk_chk_co_rule REFERENCES chk.assignment_rule (id), -- the assignment rule version that chose the bank account
    duplicate_reason  NVARCHAR(1000) NULL -- why a possible duplicate (same payee and amount) was drawn anyway
);
CREATE INDEX ix_chk_co_batch ON chk.check_origin (batch_id);
GO

-- 15.18: vouchers a preparer has taken for check preparation; others cannot prepare them until released or expired.
CREATE TABLE chk.voucher_reservation (
    dv_id       BIGINT       NOT NULL CONSTRAINT pk_chk_voucher_reservation PRIMARY KEY CONSTRAINT fk_chk_vr_dv REFERENCES ap.disbursement_voucher (id), -- the voucher
    reserved_by BIGINT       NOT NULL CONSTRAINT fk_chk_vr_user REFERENCES iam.fas_user (id), -- the preparer
    reserved_at DATETIME2(3) NOT NULL, -- when
    expires_at  DATETIME2(3) NOT NULL -- when others may take it
);
GO

-- 15.19: a print run: checks sent to the printer together on one check stock and alignment, or an alignment test.
CREATE TABLE chk.print_run (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_print_run PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_pr_public UNIQUE,
    run_no          NVARCHAR(30)     NOT NULL CONSTRAINT uq_chk_pr_no UNIQUE, -- PR-yyyy-nnnnn
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_chk_pr_bank REFERENCES cash.bank_account (id), -- the account's checks
    kind            NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_pr_kind CHECK (kind IN ('CHECKS', 'ALIGNMENT')), -- checks, or a test print without a check
    check_stock     NVARCHAR(200)    NULL, -- the check form, from the bank interface profile
    offset_top_mm   DECIMAL(5,1)     NOT NULL, -- alignment used
    offset_left_mm  DECIMAL(5,1)     NOT NULL, -- alignment used
    check_count     INT              NOT NULL, -- checks in the run
    total_amount    DECIMAL(19,4)    NOT NULL, -- their total
    printed_by      BIGINT           NOT NULL CONSTRAINT fk_chk_pr_printer REFERENCES iam.fas_user (id), -- who printed
    printed_at      DATETIME2(3)     NOT NULL, -- when
    confirmed_by    BIGINT           NULL CONSTRAINT fk_chk_pr_confirmer REFERENCES iam.fas_user (id), -- who confirmed the forms came out right
    confirmed_at    DATETIME2(3)     NULL, -- when
    spoiled_count   INT              NOT NULL CONSTRAINT df_chk_pr_spoiled DEFAULT 0 -- forms reported spoiled at confirmation
);
CREATE SEQUENCE chk.print_run_seq AS BIGINT START WITH 1; -- numbers of print runs

-- The checks of a print run, in print order.
CREATE TABLE chk.print_run_item (
    run_id   BIGINT     NOT NULL CONSTRAINT fk_chk_pri_run REFERENCES chk.print_run (id), -- the run
    check_id BIGINT     NOT NULL CONSTRAINT fk_chk_pri_check REFERENCES chk.[check] (id), -- the check
    seq      INT        NOT NULL, -- print order
    outcome  NVARCHAR(8) NULL CONSTRAINT ck_chk_pri_outcome CHECK (outcome IS NULL OR outcome IN ('PRINTED', 'SPOILED')), -- set at confirmation
    CONSTRAINT pk_chk_print_run_item PRIMARY KEY (run_id, check_id)
);
CREATE INDEX ix_chk_pri_check ON chk.print_run_item (check_id);

-- 15.19: a reprint of a check already printed, allowed once when another person approves it (CHK_REPRINT).
CREATE TABLE chk.reprint_request (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_reprint_request PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_rr_public UNIQUE,
    check_id        BIGINT           NOT NULL CONSTRAINT fk_chk_rr_check REFERENCES chk.[check] (id), -- the check
    reason          NVARCHAR(1000)   NOT NULL, -- why it must be printed again
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_chk_rr_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'USED')), -- USED once printed
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_chk_rr_requester REFERENCES iam.fas_user (id), -- who asked
    requested_at    DATETIME2(3)     NOT NULL, -- when
    decided_by      BIGINT           NULL CONSTRAINT fk_chk_rr_decider REFERENCES iam.fas_user (id), -- who approved or rejected
    decided_at      DATETIME2(3)     NULL, -- when
    decision_reason NVARCHAR(1000)   NULL, -- the approver's remarks
    used_by         BIGINT           NULL CONSTRAINT fk_chk_rr_user REFERENCES iam.fas_user (id), -- who printed the reprint
    used_at         DATETIME2(3)     NULL, -- when
    row_version     BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT ck_chk_rr_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_chk_rr_open ON chk.reprint_request (check_id) WHERE status IN ('PENDING', 'APPROVED');
GO

-- 15.14: a positive pay file of one bank account: the checks issued and voided since the last file, in the bank's layout.
CREATE TABLE chk.positive_pay_file (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_positive_pay_file PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_ppf_public UNIQUE,
    file_no           NVARCHAR(40)     NOT NULL CONSTRAINT uq_chk_ppf_no UNIQUE, -- PP-<account>-yyyymmdd-nn
    bank_account_id   BIGINT           NOT NULL CONSTRAINT fk_chk_ppf_bank REFERENCES cash.bank_account (id), -- the account
    interface_id      BIGINT           NOT NULL CONSTRAINT fk_chk_ppf_interface REFERENCES chk.bank_interface (id), -- the profile version whose layout was used
    file_name         NVARCHAR(200)    NOT NULL, -- the file name sent to the bank
    content           NVARCHAR(MAX)    NOT NULL, -- the file as sent (carries full account numbers: shown only to check preparers)
    sha256            CHAR(64)         NOT NULL, -- hash of the content
    issue_count       INT              NOT NULL, -- checks reported issued
    void_count        INT              NOT NULL, -- checks reported void
    total_amount      DECIMAL(19,4)    NOT NULL, -- total of the issued checks
    generated_by      BIGINT           NULL CONSTRAINT fk_chk_ppf_generator REFERENCES iam.fas_user (id), -- who generated it (NULL = the nightly job)
    generated_at      DATETIME2(3)     NOT NULL, -- when
    status            NVARCHAR(12)     NOT NULL CONSTRAINT ck_chk_ppf_status CHECK (status IN ('GENERATED', 'SENT', 'DOWNLOADED', 'ACKNOWLEDGED', 'REJECTED')), -- delivery and the bank's answer
    sent_by           BIGINT           NULL CONSTRAINT fk_chk_ppf_sender REFERENCES iam.fas_user (id), -- who sent or downloaded it
    sent_at           DATETIME2(3)     NULL, -- when
    outbox_message_id UNIQUEIDENTIFIER NULL, -- the outbox message for API or SFTP delivery
    ack_by            BIGINT           NULL CONSTRAINT fk_chk_ppf_acker REFERENCES iam.fas_user (id), -- who recorded the bank's answer
    ack_at            DATETIME2(3)     NULL, -- when
    ack_reference     NVARCHAR(100)    NULL, -- the bank's acknowledgement reference
    ack_note          NVARCHAR(1000)   NULL, -- the bank's remarks (for a rejection, why)
    row_version       BIGINT           NOT NULL -- optimistic locking
);
CREATE INDEX ix_chk_ppf_bank ON chk.positive_pay_file (bank_account_id, generated_at);

-- The checks reported in a positive pay file; a check is reported issued once and void once, unless its file was rejected.
CREATE TABLE chk.positive_pay_item (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_chk_positive_pay_item PRIMARY KEY,
    file_id     BIGINT          NOT NULL CONSTRAINT fk_chk_ppi_file REFERENCES chk.positive_pay_file (id), -- the file
    check_id    BIGINT          NOT NULL CONSTRAINT fk_chk_ppi_check REFERENCES chk.[check] (id), -- the check
    action      NVARCHAR(5)     NOT NULL CONSTRAINT ck_chk_ppi_action CHECK (action IN ('ISSUE', 'VOID')), -- issued or void
    check_no    NVARCHAR(20)    NOT NULL, -- as reported
    check_date  DATE            NOT NULL, -- as reported
    amount      DECIMAL(19,4)   NOT NULL, -- as reported (in the account's currency)
    payee_name  NVARCHAR(300)   NOT NULL, -- as reported
    superseded  BIT             NOT NULL CONSTRAINT df_chk_ppi_superseded DEFAULT 0 -- its file was rejected: to be reported again
);
CREATE UNIQUE INDEX uq_chk_ppi_once ON chk.positive_pay_item (check_id, action) WHERE superseded = 0;

-- 15.14: a positive pay exception reported by the bank (a check presented that does not match what PCSO issued), the
-- system's finding and the treasurer's decision to pay or return it (not the person who recorded it).
CREATE TABLE chk.positive_pay_exception (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_chk_positive_pay_exception PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_chk_ppe_public UNIQUE,
    bank_account_id  BIGINT           NOT NULL CONSTRAINT fk_chk_ppe_bank REFERENCES cash.bank_account (id), -- the account
    presented_on     DATE             NOT NULL, -- when the check was presented
    check_no         NVARCHAR(20)     NOT NULL, -- as presented
    presented_amount DECIMAL(19,4)    NOT NULL, -- as presented
    presented_payee  NVARCHAR(300)    NULL, -- as presented, if the bank reads it
    bank_reason      NVARCHAR(300)    NULL, -- the bank's reason for the exception
    check_id         BIGINT           NULL CONSTRAINT fk_chk_ppe_check REFERENCES chk.[check] (id), -- PCSO's check of that number, if any
    finding          NVARCHAR(16)     NOT NULL CONSTRAINT ck_chk_ppe_finding CHECK (finding IN ('MATCHES', 'AMOUNT_DIFFERS', 'PAYEE_DIFFERS', 'NOT_ISSUED', 'VOIDED', 'NOT_REPORTED', 'ALREADY_PAID', 'NOT_RELEASED')), -- what the system found
    suggested        NVARCHAR(6)      NOT NULL CONSTRAINT ck_chk_ppe_suggested CHECK (suggested IN ('PAY', 'RETURN')), -- the system's suggestion
    decision         NVARCHAR(6)      NULL CONSTRAINT ck_chk_ppe_decision CHECK (decision IS NULL OR decision IN ('PAY', 'RETURN')), -- the treasurer's decision
    decision_reason  NVARCHAR(1000)   NULL, -- why
    recorded_by      BIGINT           NOT NULL CONSTRAINT fk_chk_ppe_recorder REFERENCES iam.fas_user (id), -- who recorded the bank's exception
    recorded_at      DATETIME2(3)     NOT NULL, -- when
    decided_by       BIGINT           NULL CONSTRAINT fk_chk_ppe_decider REFERENCES iam.fas_user (id), -- who decided
    decided_at       DATETIME2(3)     NULL, -- when
    row_version      BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT ck_chk_ppe_sod CHECK (decided_by IS NULL OR decided_by <> recorded_by)
);
GO

-- Settings (approved, effective-dated): the look-back for possible duplicate checks and how long a reservation lasts.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.duplicate-window-days', N'Possible duplicate checks (TOR 15.18): a live check to the same payee for the same amount within this many days stops preparation until the preparer gives a reason (built-in: 30)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.reservation-minutes', N'Vouchers taken for check preparation (TOR 15.18) are held for the preparer for this many minutes (built-in: 30)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- Permissions and who holds them.
INSERT INTO iam.permission (code, module, description) VALUES
    ('chk:rule:manage', 'checkmanagement', N'Propose check assignment rules (which bank account pays which vouchers)'),
    ('chk:rule:approve', 'checkmanagement', N'Approve check assignment rules'),
    ('chk:interface:manage', 'checkmanagement', N'Propose bank interface profiles (file layouts, delivery, check stock and alignment)'),
    ('chk:interface:approve', 'checkmanagement', N'Approve bank interface profiles'),
    ('chk:manual:approve', 'checkmanagement', N'Approve manual (hand-written) checks'),
    ('chk:reprint:approve', 'checkmanagement', N'Approve reprints of checks already printed'),
    ('chk:positive-pay:manage', 'checkmanagement', N'Generate and send positive pay files and record the bank''s answers and exceptions'),
    ('chk:positive-pay:decide', 'checkmanagement', N'Decide whether a positive pay exception is paid or returned');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('TREASURY_OFFICER', 'chk:rule:manage'), ('TREASURY_OFFICER', 'chk:interface:manage'), ('TREASURY_OFFICER', 'chk:positive-pay:manage'),
    ('TREASURY_OFFICER', 'chk:check:read'),
    ('TREASURER', 'chk:rule:approve'), ('TREASURER', 'chk:interface:approve'), ('TREASURER', 'chk:manual:approve'),
    ('TREASURER', 'chk:reprint:approve'), ('TREASURER', 'chk:positive-pay:decide'),
    ('CHECK_PREPARER', 'chk:positive-pay:manage')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);
GO

-- Approvals: manual checks by amount band (demo bands for PCSO's approval, CL-016), rules, profiles and reprints.
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CHK_MANUAL', N'Manual check', N'A check written by hand for an approved voucher (TOR 15.9), approved level by level by amount', 0),
    (NEWID(), 'CHK_ASSIGN_RULE', N'Check assignment rule', N'A rule that assigns vouchers'' checks to a bank account (TOR 15.11)', 0),
    (NEWID(), 'CHK_BANK_INTERFACE', N'Bank interface profile', N'File layouts, delivery and check stock for a bank (TOR 15.14, 15.15)', 0),
    (NEWID(), 'CHK_REPRINT', N'Check reprint', N'Printing again a check already printed (TOR 15.19)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V11_3',
       SYSUTCDATETIME(), N'Baseline: demo levels and amount bands for PCSO''s approval (CL-016)', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('CHK_MANUAL', 'CHK_ASSIGN_RULE', 'CHK_BANK_INTERFACE', 'CHK_REPRINT');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission, min_amount, sla_hours)
SELECT v.id, s.step_no, s.step_name, s.permission, s.min_amount, s.sla
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES
    ('CHK_MANUAL', 1, N'Treasurer approval', 'chk:manual:approve', NULL, 8),
    ('CHK_MANUAL', 2, N'Finance Head approval', 'wf:level:finance-head', 500000.00, 8),
    ('CHK_MANUAL', 3, N'General Manager approval', 'wf:level:gm', 5000000.00, 16),
    ('CHK_ASSIGN_RULE', 1, N'Treasurer approval', 'chk:rule:approve', NULL, 16),
    ('CHK_BANK_INTERFACE', 1, N'Treasurer approval', 'chk:interface:approve', NULL, 16),
    ('CHK_REPRINT', 1, N'Treasurer approval', 'chk:reprint:approve', NULL, 8)
) AS s (document_type, step_no, step_name, permission, min_amount, sla) ON s.document_type = d.document_type
WHERE v.version_no = 1;
GO
