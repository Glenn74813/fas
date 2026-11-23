-- Increment 52: the high-priority gaps of the review against the COA references (docs/phase1/references-compliance).
-- Values the rules leave to the agency (the low-valued limit, claim types and their documents, whether advances need a
-- bond) are PCSO's settings; none is seeded. Accounts come from posting rules PCSO approves.

-- 1. Accountable officers' fidelity bonds (PD 1445 s.101; GAM Vol. I ch. 6). The rule that no further cash advance is
--    granted until the previous one is settled (PD 1445 s.89) needs no table.
CREATE TABLE ar.fidelity_bond (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fidelity_bond PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fbond_public UNIQUE,
    employee_id  BIGINT           NOT NULL CONSTRAINT fk_fbond_employee REFERENCES ar.employee (id),
    bond_no      NVARCHAR(60)     NOT NULL,
    issuer       NVARCHAR(200)    NOT NULL,      -- e.g. the Bureau of the Treasury's Fidelity Bond Division
    amount       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_fbond_amount CHECK (amount > 0),
    valid_from   DATE             NOT NULL,
    valid_to     DATE             NOT NULL,
    status       NVARCHAR(10)     NOT NULL CONSTRAINT ck_fbond_status CHECK (status IN ('ACTIVE', 'CANCELLED')),
    cancel_reason NVARCHAR(1000)  NULL,
    created_by   BIGINT           NOT NULL,
    created_at   DATETIME2(3)     NOT NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT ck_fbond_period CHECK (valid_to >= valid_from)
);
CREATE INDEX ix_fbond_employee ON ar.fidelity_bond (employee_id, status);

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ar.advance-bond-required', N'Whether a cash advance needs a fidelity bond of the employee valid on the advance date and at least the advance amount (true or false)',
     'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- 2. Low- and high-valued semi-expendable property (COA Circular 2022-004 §4.8-4.14).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fa.semi-expendable-low-value-limit', N'Unit cost up to which a semi-expendable item is low-valued (COA Circular 2022-004 §4.8: PHP 5,000.00); above it, high-valued',
     'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL);

ALTER TABLE fa.accountability ADD value_class NVARCHAR(4) NULL CONSTRAINT ck_acc_value_class CHECK (value_class IN ('LOW', 'HIGH')),
    reissue_justification NVARCHAR(1000) NULL;

-- an ICS line whose low-valued item reached the end of its useful life: accountability ends (§4.9a, 4.10)
ALTER TABLE fa.accountability_line ADD life_ended_on DATE NULL;

ALTER TABLE fa.asset_event DROP CONSTRAINT ck_aevent_type;
ALTER TABLE fa.asset_event ADD CONSTRAINT ck_aevent_type CHECK (event_type IN
    ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED',
     'IMPAIRED', 'TAGGED', 'COUNTED', 'REPAIR', 'IMPROVED', 'RECLASSIFIED', 'LIFE_ENDED', 'LOSS_REPORTED', 'RELIEF'));

ALTER TABLE fa.asset DROP CONSTRAINT ck_asset_status;
ALTER TABLE fa.asset ADD CONSTRAINT ck_asset_status CHECK (status IN
    ('PENDING', 'IN_STORAGE', 'ISSUED', 'FOR_REPAIR', 'UNSERVICEABLE', 'LOST', 'STOLEN', 'DAMAGED', 'DESTROYED', 'DISPOSED', 'REJECTED', 'LIFE_ENDED'));

-- 3. Loss of property and relief from accountability (PD 1445 s.73; C2022-004 §4.17-4.19; GAM Vol. I ch. 10 §41).
CREATE TABLE fa.loss_report (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_loss_report PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_loss_public UNIQUE,
    asset_id             BIGINT           NOT NULL CONSTRAINT fk_loss_asset REFERENCES fa.asset (id),
    kind                 NVARCHAR(10)     NOT NULL CONSTRAINT ck_loss_kind CHECK (kind IN ('LOST', 'STOLEN', 'DAMAGED', 'DESTROYED')),
    report_date          DATE             NOT NULL,      -- the RLSDDP/RLSDDSP submitted to Accounting
    circumstances        NVARCHAR(2000)   NOT NULL,
    accountable_employee_id BIGINT        NULL,          -- custodian (issued) or the property officer (unissued)
    accountable_name     NVARCHAR(300)    NOT NULL,
    issued               BIT              NOT NULL,      -- in an end-user's custody when lost
    carrying_amount      DECIMAL(19,4)    NOT NULL,
    replacement_cost     DECIMAL(19,4)    NULL,          -- current replacement cost, same condition (§4.19)
    charge_amount        DECIMAL(19,4)    NOT NULL,      -- the amount the officer is answerable for
    relief_due           DATE             NOT NULL,      -- 30 days from the report (PD 1445 s.73)
    relief_requested_on  DATE             NULL,
    relief_reference     NVARCHAR(200)    NULL,
    status               NVARCHAR(16)     NOT NULL CONSTRAINT ck_loss_status CHECK (status IN
                             ('REPORTED', 'RELIEF_REQUESTED', 'CHARGED', 'RELIEVED', 'RELIEF_DENIED')),
    charge_journal_id    UNIQUEIDENTIFIER NULL,          -- Dr Due from Officers and Employees / Cr Other Deferred Credits
    relief_journal_id    UNIQUEIDENTIFIER NULL,          -- its reversal once relief is granted
    decision_date        DATE             NULL,
    decision_reference   NVARCHAR(200)    NULL,
    created_by           BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_loss_amounts CHECK (carrying_amount >= 0 AND charge_amount >= 0 AND (replacement_cost IS NULL OR replacement_cost >= 0))
);
CREATE INDEX ix_loss_status ON fa.loss_report (status, relief_due);
CREATE UNIQUE INDEX uq_loss_open_asset ON fa.loss_report (asset_id) WHERE status <> 'RELIEVED';

-- 4. COA audit findings: the status of prior-year audit recommendations (AAPSI) and notices of suspension,
--    disallowance and charge with their settlement.
GO
CREATE SCHEMA coa;
GO

CREATE TABLE coa.audit_recommendation (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_audit_rec PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_audit_rec_public UNIQUE,
    audit_year       INT              NOT NULL CONSTRAINT ck_audit_rec_year CHECK (audit_year BETWEEN 2000 AND 2100),
    report_reference NVARCHAR(200)    NOT NULL,      -- e.g. the Annual Audit Report and its page or paragraph
    observation      NVARCHAR(4000)   NOT NULL,
    recommendation   NVARCHAR(4000)   NOT NULL,
    office_id        BIGINT           NULL CONSTRAINT fk_audit_rec_office REFERENCES org.org_unit (id),
    responsible      NVARCHAR(300)    NULL,
    target_date      DATE             NULL,
    status           NVARCHAR(20)     NOT NULL CONSTRAINT ck_audit_rec_status CHECK (status IN
                         ('NOT_IMPLEMENTED', 'PARTIAL', 'IMPLEMENTED', 'NOT_APPLICABLE')),
    action_taken     NVARCHAR(4000)   NULL,
    reason           NVARCHAR(2000)   NULL,          -- for partial or no implementation
    status_date      DATE             NULL,
    created_by       BIGINT           NOT NULL,
    created_at       DATETIME2(3)     NOT NULL,
    updated_by       BIGINT           NULL,
    updated_at       DATETIME2(3)     NULL,
    row_version      BIGINT           NOT NULL
);
CREATE INDEX ix_audit_rec_year ON coa.audit_recommendation (audit_year, status);

CREATE TABLE coa.audit_notice (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_audit_notice PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_audit_notice_public UNIQUE,
    notice_type      NVARCHAR(12)     NOT NULL CONSTRAINT ck_audit_notice_type CHECK (notice_type IN ('SUSPENSION', 'DISALLOWANCE', 'CHARGE')),
    notice_no        NVARCHAR(60)     NOT NULL,
    notice_date      DATE             NOT NULL,
    received_on      DATE             NOT NULL,
    transaction_ref  NVARCHAR(200)    NOT NULL,      -- the voucher, check or document concerned
    amount           DECIMAL(19,4)    NOT NULL CONSTRAINT ck_audit_notice_amount CHECK (amount > 0),
    reason           NVARCHAR(4000)   NOT NULL,
    persons_liable   NVARCHAR(2000)   NULL,
    response_due     DATE             NULL,          -- 90 days to comply with a suspension; 6 months to appeal (2009 RRPC)
    status           NVARCHAR(12)     NOT NULL CONSTRAINT ck_audit_notice_status CHECK (status IN
                         ('OPEN', 'APPEALED', 'SETTLED', 'LIFTED')),
    settled_amount   DECIMAL(19,4)    NOT NULL,
    closing_reference NVARCHAR(200)   NULL,          -- the Notice of Settlement of Suspension/Disallowance/Charge
    closed_on        DATE             NULL,
    remarks          NVARCHAR(2000)   NULL,
    created_by       BIGINT           NOT NULL,
    created_at       DATETIME2(3)     NOT NULL,
    row_version      BIGINT           NOT NULL,
    CONSTRAINT ck_audit_notice_settled CHECK (settled_amount >= 0 AND settled_amount <= amount)
);
CREATE UNIQUE INDEX uq_audit_notice_no ON coa.audit_notice (notice_type, notice_no);

-- 5. Supporting documents on vouchers, journals, invoices, receipts and liquidations (PD 1445 s.4(6)), and the
--    documents each kind of claim needs before its voucher is submitted (setting ap.claim-types).
CREATE TABLE doc.supporting_document (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_supporting_doc PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_supporting_doc_public UNIQUE,
    owner_type    NVARCHAR(30)     NOT NULL,
    owner_ref     NVARCHAR(100)    NOT NULL,
    document_kind NVARCHAR(200)    NOT NULL,      -- e.g. "Sales invoice", "Inspection and Acceptance Report"
    attachment_id UNIQUEIDENTIFIER NOT NULL,
    file_name     NVARCHAR(255)    NOT NULL,
    uploaded_by   BIGINT           NOT NULL,
    uploaded_at   DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL
);
CREATE INDEX ix_supporting_doc_owner ON doc.supporting_document (owner_type, owner_ref);

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.claim-types', N'Kinds of claim and the supporting documents each needs before its voucher is submitted (COA Circular 2012-001): JSON list of {"code": "SUPPLIES", "name": "Purchase of supplies", "documents": ["Purchase order", "Sales invoice"]}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);

ALTER TABLE ap.disbursement_voucher ADD claim_type NVARCHAR(30) NULL;

-- 6. Dishonored checks (GAM Vol. I ch. 5 §32-34) and cash overages and shortages of collecting officers (§35-36).
ALTER TABLE cash.receipt DROP CONSTRAINT ck_receipt_status;
ALTER TABLE cash.receipt ADD CONSTRAINT ck_receipt_status CHECK (status IN ('ISSUED', 'CANCEL_PENDING', 'CANCELLED', 'DISHONORED'));

CREATE TABLE cash.dishonored_check (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_dishonored_check PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_dishonored_public UNIQUE,
    notice_no         NVARCHAR(60)     NOT NULL CONSTRAINT uq_dishonored_notice UNIQUE,   -- Notice of Dishonored Checks (App. 25)
    number_allocation_id UNIQUEIDENTIFIER NOT NULL,
    receipt_id        BIGINT           NOT NULL CONSTRAINT fk_dishonored_receipt REFERENCES cash.receipt (id),
    payment_id        BIGINT           NOT NULL CONSTRAINT fk_dishonored_payment REFERENCES cash.receipt_payment (id),
    bank_account_id   BIGINT           NOT NULL CONSTRAINT fk_dishonored_bank REFERENCES cash.bank_account (id),
    returned_on       DATE             NOT NULL,      -- date of the bank's debit memo
    reason            NVARCHAR(200)    NOT NULL,      -- e.g. DAIF, DAUD, account closed
    amount            DECIMAL(19,4)    NOT NULL CONSTRAINT ck_dishonored_amount CHECK (amount > 0),
    journal_id        UNIQUEIDENTIFIER NOT NULL,      -- Dr Other Receivables / Cr Cash in Bank
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_dishonored_status CHECK (status IN ('OPEN', 'REDEEMED')),
    redeemed_receipt_id BIGINT         NULL CONSTRAINT fk_dishonored_redeemed REFERENCES cash.receipt (id),
    redeemed_on       DATE             NULL,
    created_by        BIGINT           NOT NULL,
    created_at        DATETIME2(3)     NOT NULL,
    row_version       BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_dishonored_payment ON cash.dishonored_check (payment_id);
CREATE UNIQUE INDEX uq_dishonored_redeemed ON cash.dishonored_check (redeemed_receipt_id) WHERE redeemed_receipt_id IS NOT NULL;

CREATE TABLE cash.cash_variance (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cash_variance PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_variance_public UNIQUE,
    kind              NVARCHAR(8)      NOT NULL CONSTRAINT ck_variance_kind CHECK (kind IN ('OVERAGE', 'SHORTAGE')),
    officer_id        BIGINT           NOT NULL CONSTRAINT fk_variance_officer REFERENCES iam.fas_user (id),   -- the collecting officer
    fund_code         NVARCHAR(30)     NOT NULL CONSTRAINT fk_variance_fund REFERENCES org.fund (code),
    org_unit_id       BIGINT           NOT NULL CONSTRAINT fk_variance_unit REFERENCES org.org_unit (id),
    count_date        DATE             NOT NULL,
    amount            DECIMAL(19,4)    NOT NULL CONSTRAINT ck_variance_amount CHECK (amount > 0),
    explanation       NVARCHAR(2000)   NOT NULL,
    journal_id        UNIQUEIDENTIFIER NOT NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_variance_status CHECK (status IN ('RECORDED', 'RESTITUTED')),
    restitution_receipt_id BIGINT      NULL CONSTRAINT fk_variance_receipt REFERENCES cash.receipt (id),
    recorded_by       BIGINT           NOT NULL CONSTRAINT fk_variance_recorder REFERENCES iam.fas_user (id),
    recorded_at       DATETIME2(3)     NOT NULL,
    row_version       BIGINT           NOT NULL,
    CONSTRAINT ck_variance_sod CHECK (recorded_by <> officer_id)
);

INSERT INTO iam.permission (code, module, description) VALUES
    ('coa:findings:read', 'coaaudit', N'View the status of COA audit recommendations and the notices of suspension, disallowance and charge'),
    ('coa:findings:manage', 'coaaudit', N'Record COA audit recommendations and notices and update their status'),
    ('cash:dishonored:record', 'cashmanagement', N'Record dishonored checks (Notice of Dishonored Checks) and their redemption'),
    ('cash:variance:record', 'cashmanagement', N'Record cash overages and shortages of collecting officers'),
    ('fa:loss:manage', 'fixedassets', N'Record reports of lost, stolen, damaged or destroyed property and the relief from accountability');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('AUDITOR', 'coa:findings:read'), ('CHIEF_ACCOUNTANT', 'coa:findings:read'), ('CHIEF_ACCOUNTANT', 'coa:findings:manage'),
    ('CONTROLLER', 'coa:findings:read'), ('CONTROLLER', 'coa:findings:manage'), ('ACCOUNTANT', 'coa:findings:read'),
    ('TREASURER', 'coa:findings:read'), ('TREASURER', 'cash:dishonored:record'), ('TREASURER', 'cash:variance:record'),
    ('CHIEF_ACCOUNTANT', 'cash:dishonored:record'), ('ACCOUNTANT', 'fa:loss:manage'), ('CHIEF_ACCOUNTANT', 'fa:loss:manage'),
    ('PROPERTY_OFFICER', 'fa:loss:manage')) m (code, p) ON m.code = r.code;
