-- Phase 3: disbursement vouchers (TOR 11, 13, 14) and check disbursement (TOR 15).
-- Accounts come from approved posting rules (G §4); tax rates from the approved ap.withholding-taxes setting.

CREATE SCHEMA ap;
GO
CREATE SCHEMA chk;
GO

CREATE TABLE ap.disbursement_voucher (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_dv PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_dv_public UNIQUE,
    dv_no            NVARCHAR(60)     NULL,                   -- per-fund series (TOR 11.2, 13.7), assigned on submission
    number_allocation_id UNIQUEIDENTIFIER NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_dv_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_dv_unit REFERENCES org.org_unit (id),
    supplier_id      BIGINT           NOT NULL CONSTRAINT fk_dv_supplier REFERENCES sup.supplier (id),
    payee_name       NVARCHAR(300)    NOT NULL,
    dv_date          DATE             NOT NULL,
    particulars      NVARCHAR(2000)   NOT NULL,
    gross_amount     DECIMAL(19,4)    NOT NULL,
    tax_amount       DECIMAL(19,4)    NOT NULL,
    net_amount       DECIMAL(19,4)    NOT NULL,
    status           NVARCHAR(20)     NOT NULL CONSTRAINT ck_dv_status CHECK (status IN
                         ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'PAID', 'CANCEL_PENDING', 'CANCELLED', 'REJECTED')),
    budget_acknowledgement NVARCHAR(1000) NULL,               -- soft budget warning accepted at submission
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_dv_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL,
    approved_at      DATETIME2(3)     NULL,
    payable_account  NVARCHAR(50)     NULL,                   -- AP control account credited at approval
    journal_id       UNIQUEIDENTIFIER NULL,
    cancel_journal_id UNIQUEIDENTIFIER NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    paid_at          DATETIME2(3)     NULL,
    decision_reason  NVARCHAR(1000)   NULL,
    row_version      BIGINT           NOT NULL,
    CONSTRAINT ck_dv_net CHECK (net_amount = gross_amount - tax_amount AND net_amount > 0),
    CONSTRAINT ck_dv_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_dv_no ON ap.disbursement_voucher (dv_no) WHERE dv_no IS NOT NULL;
CREATE INDEX ix_dv_status ON ap.disbursement_voucher (status, fund_code);
CREATE INDEX ix_dv_supplier ON ap.disbursement_voucher (supplier_id, status);

-- Several billings in one voucher (TOR 13.10), each tracked and aged (TOR 13.12).
CREATE TABLE ap.dv_billing (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_dv_billing PRIMARY KEY,
    dv_id        BIGINT          NOT NULL CONSTRAINT fk_dvb_dv REFERENCES ap.disbursement_voucher (id),
    invoice_no   NVARCHAR(60)    NOT NULL,
    invoice_date DATE            NOT NULL,
    amount       DECIMAL(19,4)   NOT NULL CONSTRAINT ck_dvb_amount CHECK (amount > 0),
    description  NVARCHAR(500)   NULL
);

-- What the payment is charged to (expense or asset accounts), with the budget line it consumed.
CREATE TABLE ap.dv_line (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_dv_line PRIMARY KEY,
    dv_id          BIGINT           NOT NULL CONSTRAINT fk_dvl_dv REFERENCES ap.disbursement_voucher (id),
    line_no        INT              NOT NULL,
    account_code   NVARCHAR(50)     NOT NULL,
    description    NVARCHAR(500)    NULL,
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_dvl_amount CHECK (amount > 0),
    budget_line_id UNIQUEIDENTIFIER NULL,
    CONSTRAINT uq_dvl UNIQUE (dv_id, line_no)
);

-- Taxes withheld, computed from the supplier's tax category and the approved rates (TOR 11.3).
CREATE TABLE ap.dv_tax (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_dv_tax PRIMARY KEY,
    dv_id       BIGINT          NOT NULL CONSTRAINT fk_dvt_dv REFERENCES ap.disbursement_voucher (id),
    tax_code    NVARCHAR(30)    NOT NULL,
    description NVARCHAR(200)   NOT NULL,
    base_amount DECIMAL(19,4)   NOT NULL,
    rate        DECIMAL(9,6)    NOT NULL,
    amount      DECIMAL(19,4)   NOT NULL CONSTRAINT ck_dvt_amount CHECK (amount >= 0)
);

-- Check booklets registered per bank account; checks are numbered from them in order.
CREATE TABLE chk.check_booklet (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check_booklet PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_check_booklet_public UNIQUE,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_cb_bank REFERENCES cash.bank_account (id),
    first_no        BIGINT           NOT NULL,
    last_no         BIGINT           NOT NULL,
    next_no         BIGINT           NOT NULL,
    digits          INT              NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_cb_status CHECK (status IN ('ACTIVE', 'USED_UP', 'RETIRED')),
    created_by      BIGINT           NOT NULL,
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_cb_range CHECK (last_no >= first_no AND next_no BETWEEN first_no AND last_no + 1)
);

CREATE TABLE chk.[check] (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_check_public UNIQUE,
    check_no        NVARCHAR(20)     NOT NULL,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_check_bank REFERENCES cash.bank_account (id),
    booklet_id      BIGINT           NOT NULL CONSTRAINT fk_check_booklet REFERENCES chk.check_booklet (id),
    dv_id           BIGINT           NOT NULL CONSTRAINT fk_check_dv REFERENCES ap.disbursement_voucher (id),
    payee_name      NVARCHAR(300)    NOT NULL,
    amount          DECIMAL(19,4)    NOT NULL CONSTRAINT ck_check_amount CHECK (amount > 0),
    check_date      DATE             NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_check_status CHECK (status IN
                        ('PREPARED', 'PARTLY_SIGNED', 'AVAILABLE', 'RELEASED', 'CANCEL_PENDING', 'CANCELLED',
                         'STALE_PENDING', 'STALE')),
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_check_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    signed1_by      BIGINT           NULL,
    signed1_at      DATETIME2(3)     NULL,
    signed2_by      BIGINT           NULL,
    signed2_at      DATETIME2(3)     NULL,
    released_at     DATETIME2(3)     NULL,
    released_by     BIGINT           NULL,
    released_to     NVARCHAR(300)    NULL,
    journal_id      UNIQUEIDENTIFIER NOT NULL,
    cancel_journal_id UNIQUEIDENTIFIER NULL,
    stale_journal_id UNIQUEIDENTIFIER NULL,
    status_reason   NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT uq_check_no UNIQUE (bank_account_id, check_no),
    -- Two different signatories, neither of them the preparer (TOR 10.1.6; SOD).
    CONSTRAINT ck_check_sign CHECK ((signed1_by IS NULL OR signed1_by <> prepared_by)
        AND (signed2_by IS NULL OR (signed2_by <> prepared_by AND signed2_by <> signed1_by)))
);
-- One live check per voucher.
CREATE UNIQUE INDEX uq_check_dv ON chk.[check] (dv_id) WHERE status <> 'CANCELLED';
CREATE INDEX ix_check_status ON chk.[check] (status, check_date);

CREATE TABLE chk.check_status_history (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_check_status_history PRIMARY KEY,
    check_id    BIGINT          NOT NULL CONSTRAINT fk_csh_check REFERENCES chk.[check] (id),
    from_status NVARCHAR(20)    NULL,
    to_status   NVARCHAR(20)    NOT NULL,
    changed_by  BIGINT          NULL,
    changed_at  DATETIME2(3)    NOT NULL,
    reason      NVARCHAR(1000)  NULL
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ap:dv:read', 'accountspayable', N'View disbursement vouchers and payables reports'),
    ('ap:dv:create', 'accountspayable', N'Prepare disbursement vouchers and request their cancellation'),
    ('ap:dv:approve', 'accountspayable', N'Approve disbursement vouchers'),
    ('chk:check:read', 'checkmanagement', N'View checks and the check register'),
    ('chk:check:prepare', 'checkmanagement', N'Prepare checks for approved vouchers; register check booklets'),
    ('chk:check:sign1', 'checkmanagement', N'First (countersigning) signatory'),
    ('chk:check:sign2', 'checkmanagement', N'Principal signatory; a check is available once signed (TOR 15.17)'),
    ('chk:check:release', 'checkmanagement', N'Release checks to payees'),
    ('chk:check:approve', 'checkmanagement', N'Approve check cancellation and stale tagging');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'AP_CLERK', N'Accounts Payable Clerk', N'Prepares disbursement vouchers.', 1, 0),
    (NEWID(), 'CHECK_PREPARER', N'Check Preparer', N'Prepares checks and registers check booklets.', 1, 0),
    (NEWID(), 'CHECK_SIGNATORY_1', N'Check Signatory (countersign)', N'First signature on checks.', 1, 0),
    (NEWID(), 'CHECK_SIGNATORY_2', N'Check Signatory (principal)', N'Principal signature on checks.', 1, 0),
    (NEWID(), 'DISBURSING_OFFICER', N'Disbursing Officer', N'Releases signed checks to payees.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('AP_CLERK', 'ap:dv:read'), ('AP_CLERK', 'ap:dv:create'), ('AP_CLERK', 'sup:supplier:read'), ('AP_CLERK', 'org:unit:read'),
    ('AP_CLERK', 'acct:coa:read'), ('AP_CLERK', 'bud:budget:read'), ('AP_CLERK', 'bud:override:request'),
    ('CHIEF_ACCOUNTANT', 'ap:dv:read'), ('CHIEF_ACCOUNTANT', 'ap:dv:approve'), ('CHIEF_ACCOUNTANT', 'chk:check:read'),
    ('CONTROLLER', 'ap:dv:read'), ('CONTROLLER', 'ap:dv:approve'),
    ('CHECK_PREPARER', 'chk:check:read'), ('CHECK_PREPARER', 'chk:check:prepare'), ('CHECK_PREPARER', 'ap:dv:read'),
    ('CHECK_PREPARER', 'cash:bank:read'),
    ('CHECK_SIGNATORY_1', 'chk:check:read'), ('CHECK_SIGNATORY_1', 'chk:check:sign1'), ('CHECK_SIGNATORY_1', 'ap:dv:read'),
    ('CHECK_SIGNATORY_2', 'chk:check:read'), ('CHECK_SIGNATORY_2', 'chk:check:sign2'), ('CHECK_SIGNATORY_2', 'ap:dv:read'),
    ('DISBURSING_OFFICER', 'chk:check:read'), ('DISBURSING_OFFICER', 'chk:check:release'),
    ('TREASURER', 'chk:check:read'), ('TREASURER', 'chk:check:approve'),
    ('AUDITOR', 'ap:dv:read'), ('AUDITOR', 'chk:check:read'), ('ACCOUNTANT', 'ap:dv:read'), ('ACCOUNTANT', 'chk:check:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-04', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('CHECK_PREPARER', 'CHECK_SIGNATORY_1', N'Check preparer and check signatory cannot be the same person'),
             ('CHECK_PREPARER', 'CHECK_SIGNATORY_2', N'Check preparer and check signatory cannot be the same person'),
             ('AP_CLERK', 'CHECK_PREPARER', N'Voucher preparer and check preparer cannot be the same person')) AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AP_DV', N'Disbursement voucher', N'Approval of a disbursement voucher', 0),
    (NEWID(), 'AP_DV_CANCEL', N'Voucher cancellation', N'Cancelling an approved, unpaid voucher', 0),
    (NEWID(), 'CHK_CANCEL', N'Check cancellation', N'Cancelling or voiding an unreleased check', 0),
    (NEWID(), 'CHK_STALE', N'Stale check', N'Tagging a released check as stale (TOR 15.8)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V3_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('AP_DV', 'AP_DV_CANCEL', 'CHK_CANCEL', 'CHK_STALE');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('AP_DV', N'Voucher approval', 'ap:dv:approve'),
             ('AP_DV_CANCEL', N'Voucher approval', 'ap:dv:approve'),
             ('CHK_CANCEL', N'Treasurer approval', 'chk:check:approve'),
             ('CHK_STALE', N'Treasurer approval', 'chk:check:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO/BIR settings, not seeded (CL-061): the withholding tax table and the days after which a check is stale.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.withholding-taxes', N'Withholding taxes by supplier tax category: JSON list of {code, name, rate, base (GROSS or NET_OF_VAT), vatRate (for NET_OF_VAT), rounding (HALF_UP or HALF_EVEN), categories[]}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.stale-after-days', N'Days after its date when an unencashed check may be tagged stale', 'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
