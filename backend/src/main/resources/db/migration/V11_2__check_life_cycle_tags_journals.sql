-- Increment 92: the check's life cycle, its tags and its journals (TOR 15.5, 15.7, 15.8, 15.10, 15.12, 15.17).
-- 1. TOR 15.8, 15.10: the Journal Entry Voucher of a check tagged stale or lost, cancelled, returned or void is generated
--    the moment it is tagged and held, unposted, until the tagging is approved (CHK_STALE or CHK_CANCEL); the approval
--    posts exactly the lines the approver saw, and a refusal leaves nothing posted. Preparer and approver are
--    different people, with when each acted.
-- 2. TOR 15.12: checks tagged on hand (received into the disbursing officer's custody), with the custodian and place;
--    the release with the receiver's ID and the payee's official receipt; checks reported as disbursed in a numbered
--    report of checks disbursed, prepared by the disbursing officer and received by accounting (another person).
-- 3. TOR 15.10: blank check forms spoiled before use (never issued, nothing posted), each voided by number with the
--    treasurer's approval (CHK_FORM_VOID), so every form of a booklet is accounted for.
-- 4. TOR 15.5: the paid tag of each voucher (who, when, method and reference), kept when it is paid; earlier payments
--    are tagged from the voucher and its check.
-- 5. TOR 15.7: the stale period in months (banking practice: six months from the check's date), approved like any
--    setting; when set it is used instead of checks.stale-after-days.
-- 6. TOR 15.17: in the proposed check-signing routing (not yet approved), the principal signatory signs last, after the
--    third signatory above the amount band, so the check becomes available on the principal's signature.

-- 1. Journal Entry Vouchers held for approval ------------------------------------------------------------------------
CREATE TABLE chk.check_jev (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check_jev PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_check_jev_public UNIQUE,
    check_id        BIGINT           NOT NULL CONSTRAINT fk_cjev_check REFERENCES chk.[check] (id),
    event           NVARCHAR(10)     NOT NULL CONSTRAINT ck_cjev_event CHECK (event IN ('STALE', 'LOST', 'CANCELLED', 'RETURNED', 'VOID')),
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_cjev_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'RETURNED', 'WITHDRAWN')),
    description     NVARCHAR(1000)   NOT NULL,
    total           DECIMAL(19,4)    NOT NULL,
    reverses_journal_id UNIQUEIDENTIFIER NULL,
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_cjev_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_cjev_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    posting_date    DATE             NULL,
    journal_id      UNIQUEIDENTIFIER NULL,
    journal_no      NVARCHAR(60)     NULL,
    CONSTRAINT ck_cjev_maker_checker CHECK (decided_by IS NULL OR decided_by <> prepared_by),
    CONSTRAINT ck_cjev_posted CHECK (status <> 'POSTED' OR (journal_id IS NOT NULL AND decided_by IS NOT NULL AND decided_at IS NOT NULL))
);
CREATE UNIQUE INDEX uq_check_jev_pending ON chk.check_jev (check_id) WHERE status = 'PENDING';
CREATE INDEX ix_check_jev_status ON chk.check_jev (status, prepared_at);

CREATE TABLE chk.check_jev_line (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check_jev_line PRIMARY KEY,
    jev_id         BIGINT           NOT NULL CONSTRAINT fk_cjevl_jev REFERENCES chk.check_jev (id),
    line_no        INT              NOT NULL,
    account_code   NVARCHAR(50)     NOT NULL,
    fund_code      NVARCHAR(30)     NOT NULL,
    org_unit_id    UNIQUEIDENTIFIER NOT NULL,
    debit          DECIMAL(19,4)    NULL,
    credit         DECIMAL(19,4)    NULL,
    description    NVARCHAR(1000)   NULL,
    subledger_type NVARCHAR(30)     NULL,
    subledger_ref  NVARCHAR(100)    NULL,
    currency_code  NVARCHAR(3)      NULL,
    fc_debit       DECIMAL(19,4)    NULL,
    fc_credit      DECIMAL(19,4)    NULL,
    fx_rate        DECIMAL(19,8)    NULL,
    CONSTRAINT uq_cjevl_line UNIQUE (jev_id, line_no),
    CONSTRAINT ck_cjevl_one_side CHECK ((COALESCE(debit, 0) > 0 AND COALESCE(credit, 0) = 0) OR (COALESCE(credit, 0) > 0 AND COALESCE(debit, 0) = 0))
);
GO

-- 2. On hand, release details, reports of checks disbursed ------------------------------------------------------
CREATE TABLE chk.check_on_hand (
    id         BIGINT IDENTITY NOT NULL CONSTRAINT pk_check_on_hand PRIMARY KEY,
    check_id   BIGINT          NOT NULL CONSTRAINT fk_coh_check REFERENCES chk.[check] (id),
    custodian  NVARCHAR(200)   NOT NULL,
    location   NVARCHAR(200)   NULL,
    note       NVARCHAR(500)   NULL,
    tagged_by  BIGINT          NOT NULL CONSTRAINT fk_coh_user REFERENCES iam.fas_user (id),
    tagged_at  DATETIME2(3)    NOT NULL
);
CREATE INDEX ix_check_on_hand_check ON chk.check_on_hand (check_id, tagged_at);

CREATE TABLE chk.check_release_detail (
    check_id       BIGINT          NOT NULL CONSTRAINT pk_check_release_detail PRIMARY KEY CONSTRAINT fk_crd_check REFERENCES chk.[check] (id),
    id_type        NVARCHAR(100)   NOT NULL,
    id_number      NVARCHAR(100)   NOT NULL,
    authority      NVARCHAR(300)   NULL,
    payee_or_no    NVARCHAR(60)    NULL,
    payee_or_date  DATE            NULL,
    recorded_by    BIGINT          NOT NULL CONSTRAINT fk_crd_user REFERENCES iam.fas_user (id),
    recorded_at    DATETIME2(3)    NOT NULL,
    or_recorded_by BIGINT          NULL CONSTRAINT fk_crd_or_user REFERENCES iam.fas_user (id),
    or_recorded_at DATETIME2(3)    NULL
);

CREATE TABLE chk.disbursement_report (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_disbursement_report PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_disbursement_report_public UNIQUE,
    report_no       NVARCHAR(40)     NOT NULL CONSTRAINT uq_disbursement_report_no UNIQUE,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_dr_bank REFERENCES cash.bank_account (id),
    period_from     DATE             NOT NULL,
    period_to       DATE             NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_dr_status CHECK (status IN ('SUBMITTED', 'RECEIVED', 'RETURNED')),
    check_count     INT              NOT NULL,
    total           DECIMAL(19,4)    NOT NULL,
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_dr_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_dr_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    remarks         NVARCHAR(1000)   NULL,
    CONSTRAINT ck_dr_period CHECK (period_to >= period_from),
    CONSTRAINT ck_dr_maker_checker CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);

CREATE TABLE chk.disbursement_report_check (
    id        BIGINT IDENTITY NOT NULL CONSTRAINT pk_disbursement_report_check PRIMARY KEY,
    report_id BIGINT          NOT NULL CONSTRAINT fk_drc_report REFERENCES chk.disbursement_report (id),
    check_id  BIGINT          NOT NULL CONSTRAINT fk_drc_check REFERENCES chk.[check] (id),
    active    BIT             NOT NULL
);
-- a check is reported as disbursed once (a returned report frees its checks)
CREATE UNIQUE INDEX uq_drc_check_active ON chk.disbursement_report_check (check_id) WHERE active = 1;
CREATE INDEX ix_drc_report ON chk.disbursement_report_check (report_id);
GO

-- 3. Spoiled blank forms ------------------------------------------------------------------------------------------
CREATE TABLE chk.check_form_void (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check_form_void PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_check_form_void_public UNIQUE,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_cfv_bank REFERENCES cash.bank_account (id),
    booklet_id      BIGINT           NOT NULL CONSTRAINT fk_cfv_booklet REFERENCES chk.check_booklet (id),
    check_no        NVARCHAR(20)     NOT NULL,
    reason          NVARCHAR(1000)   NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_cfv_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_cfv_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_cfv_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    CONSTRAINT uq_cfv_number UNIQUE (bank_account_id, check_no),
    CONSTRAINT ck_cfv_maker_checker CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
GO

-- 4. Paid tags ----------------------------------------------------------------------------------------------------
CREATE TABLE chk.paid_tag (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_paid_tag PRIMARY KEY,
    dv_id       BIGINT          NOT NULL CONSTRAINT fk_pt_dv REFERENCES ap.disbursement_voucher (id),
    method      NVARCHAR(10)    NOT NULL,
    payment_ref NVARCHAR(100)   NULL,
    check_id    BIGINT          NULL CONSTRAINT fk_pt_check REFERENCES chk.[check] (id),
    paid_on     DATE            NOT NULL,
    tagged_by   BIGINT          NULL CONSTRAINT fk_pt_user REFERENCES iam.fas_user (id),
    tagged_at   DATETIME2(3)    NOT NULL,
    CONSTRAINT uq_paid_tag_dv UNIQUE (dv_id)
);
GO

INSERT INTO chk.paid_tag (dv_id, method, payment_ref, check_id, paid_on, tagged_by, tagged_at)
SELECT d.id, COALESCE(d.payment_method, 'CHECK'), d.payment_ref, c.id, CAST(DATEADD(HOUR, 8, d.paid_at) AS DATE), c.released_by, d.paid_at
FROM ap.disbursement_voucher d
OUTER APPLY (SELECT TOP 1 x.id, x.released_by FROM chk.[check] x WHERE x.dv_id = d.id AND x.released_at IS NOT NULL ORDER BY x.released_at) c
WHERE d.status = 'PAID' AND d.paid_at IS NOT NULL;
GO

-- 5. Stale period in months, the form-void approval and the new permissions ------------------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.stale-after-months', N'Months after its date when an unencashed check becomes stale (banking practice: six months); when approved it is used instead of checks.stale-after-days (TOR 15.7)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);

INSERT INTO iam.permission (code, module, description) VALUES
    ('chk:disbursed:receive', 'checkmanagement', N'Receive (or return) the disbursing officer''s report of checks disbursed, in accounting');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('ACCOUNTANT', 'chk:disbursed:receive'), ('CHIEF_ACCOUNTANT', 'chk:disbursed:receive')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CHK_FORM_VOID', N'Spoiled check form', N'Voiding a blank check form spoiled before use; nothing is posted (TOR 15.10)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V11_2',
       SYSUTCDATETIME(), N'Baseline: the treasurer''s approval, as for cancelling a check', 0
FROM wf.workflow_definition d WHERE d.document_type = 'CHK_FORM_VOID';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Treasurer approval', 'chk:check:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'CHK_FORM_VOID' AND v.version_no = 1;
GO

-- 6. The principal signs last in the proposed check-signing routing (only while it is still a proposal) -------------
UPDATE st SET
    name = CASE st.step_no WHEN 2 THEN N'Third signatory' ELSE N'Principal signature (last; the check becomes available)' END,
    approver_permission = CASE st.step_no WHEN 2 THEN 'chk:check:sign3' ELSE 'chk:check:sign2' END,
    min_amount = CASE st.step_no WHEN 2 THEN 5000000.00 ELSE NULL END
FROM wf.workflow_step st
JOIN wf.workflow_version v ON v.id = st.version_id
JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'CHK_SIGN' AND v.status = 'PENDING_APPROVAL' AND v.proposed_by IS NULL AND st.step_no IN (2, 3)
  AND (SELECT COUNT(*) FROM wf.workflow_step x WHERE x.version_id = v.id AND x.step_no = 3 AND x.approver_permission = 'chk:check:sign3') = 1;
GO
