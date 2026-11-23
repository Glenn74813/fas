-- Requests for Payment (TOR 13.1, 13.2, 13.5), schedules of prepaid and accrued expenses (TOR 13.8(3)) and penalties
-- on late delivery (TOR 13.13, 13.14).

-- A Request for Payment: an office asks AP to pay a payee, with the computed amounts encoded per charge and the
-- scanned supporting documents attached. Once approved, AP prepares the voucher from it.
CREATE TABLE ap.payment_request (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_payment_request PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_rfp_public UNIQUE,
    rfp_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_rfp_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_rfp_unit REFERENCES org.org_unit (id),
    supplier_id          BIGINT           NOT NULL CONSTRAINT fk_rfp_supplier REFERENCES sup.supplier (id),
    request_date         DATE             NOT NULL,
    purpose              NVARCHAR(2000)   NOT NULL,
    po_id                UNIQUEIDENTIFIER NULL,               -- procurement.purchase_order.public_id the request refers to
    po_no                NVARCHAR(60)     NULL,
    total_amount         DECIMAL(19,4)    NOT NULL,
    status               NVARCHAR(18)     NOT NULL CONSTRAINT ck_rfp_status CHECK (status IN
                             ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'VOUCHERED', 'REJECTED', 'CANCELLED')),
    requested_by         BIGINT           NOT NULL CONSTRAINT fk_rfp_requester REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    dv_id                BIGINT           NULL CONSTRAINT fk_rfp_dv REFERENCES ap.disbursement_voucher (id),
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_rfp_no ON ap.payment_request (rfp_no) WHERE rfp_no IS NOT NULL;
CREATE INDEX ix_rfp_status ON ap.payment_request (status, request_date);

CREATE TABLE ap.payment_request_line (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_rfp_line PRIMARY KEY,
    request_id   BIGINT          NOT NULL CONSTRAINT fk_rfpl_request REFERENCES ap.payment_request (id),
    line_no      INT             NOT NULL,
    account_code NVARCHAR(50)    NOT NULL,
    description  NVARCHAR(1000)  NULL,
    computation  NVARCHAR(500)   NULL,                        -- how the encoded amount was computed (TOR 13.5)
    amount       DECIMAL(19,4)   NOT NULL CONSTRAINT ck_rfpl_amount CHECK (amount > 0),
    CONSTRAINT uq_rfpl UNIQUE (request_id, line_no)
);

CREATE TABLE ap.payment_request_billing (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_rfp_billing PRIMARY KEY,
    request_id   BIGINT          NOT NULL CONSTRAINT fk_rfpb_request REFERENCES ap.payment_request (id),
    invoice_no   NVARCHAR(60)    NOT NULL,
    invoice_date DATE            NOT NULL,
    amount       DECIMAL(19,4)   NOT NULL CONSTRAINT ck_rfpb_amount CHECK (amount > 0),
    description  NVARCHAR(500)   NULL
);

CREATE TABLE ap.payment_request_attachment (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_rfp_attachment PRIMARY KEY,
    request_id    BIGINT           NOT NULL CONSTRAINT fk_rfpa_request REFERENCES ap.payment_request (id),
    attachment_id UNIQUEIDENTIFIER NOT NULL,
    file_name     NVARCHAR(255)    NOT NULL,
    uploaded_by   BIGINT           NOT NULL,
    uploaded_at   DATETIME2(3)     NOT NULL
);
GO

-- Schedules of prepaid and accrued expenses (TOR 13.8(3)): a prepaid amount is expensed month by month (Dr expense,
-- Cr the prepaid asset); an accrued expense is recognized month by month (Dr expense, Cr the accrued liability) and
-- settled by the vouchers that pay it.
CREATE TABLE ap.expense_schedule (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_expense_schedule PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_xs_public UNIQUE,
    kind                 NVARCHAR(8)      NOT NULL CONSTRAINT ck_xs_kind CHECK (kind IN ('PREPAID', 'ACCRUED')),
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_xs_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_xs_unit REFERENCES org.org_unit (id),
    supplier_id          BIGINT           NULL CONSTRAINT fk_xs_supplier REFERENCES sup.supplier (id),
    description          NVARCHAR(500)    NOT NULL,
    reference            NVARCHAR(100)    NULL,               -- contract, policy or voucher number
    balance_account      NVARCHAR(50)     NOT NULL,           -- prepaid asset or accrued liability
    expense_account      NVARCHAR(50)     NOT NULL,
    total_amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_xs_total CHECK (total_amount > 0),
    start_month          DATE             NOT NULL,           -- first day of the first month
    months               INT              NOT NULL CONSTRAINT ck_xs_months CHECK (months BETWEEN 1 AND 120),
    status               NVARCHAR(18)     NOT NULL CONSTRAINT ck_xs_status CHECK (status IN
                             ('PENDING_APPROVAL', 'ACTIVE', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    created_by           BIGINT           NOT NULL CONSTRAINT fk_xs_creator REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_xs_start CHECK (DAY(start_month) = 1)
);
CREATE INDEX ix_xs_status ON ap.expense_schedule (status, fund_code);

CREATE TABLE ap.expense_schedule_line (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_xs_line PRIMARY KEY,
    schedule_id BIGINT           NOT NULL CONSTRAINT fk_xsl_schedule REFERENCES ap.expense_schedule (id),
    period_no   INT              NOT NULL,
    period      DATE             NOT NULL,                    -- first day of the month
    amount      DECIMAL(19,4)    NOT NULL CONSTRAINT ck_xsl_amount CHECK (amount > 0),
    journal_id  UNIQUEIDENTIFIER NULL,
    posted_at   DATETIME2(3)     NULL,
    CONSTRAINT uq_xsl UNIQUE (schedule_id, period_no)
);
CREATE INDEX ix_xsl_due ON ap.expense_schedule_line (period) WHERE journal_id IS NULL;

-- vouchers that pay an accrued expense
CREATE TABLE ap.expense_settlement (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_xs_settlement PRIMARY KEY,
    schedule_id BIGINT           NOT NULL CONSTRAINT fk_xss_schedule REFERENCES ap.expense_schedule (id),
    dv_id       BIGINT           NOT NULL CONSTRAINT fk_xss_dv REFERENCES ap.disbursement_voucher (id),
    amount      DECIMAL(19,4)    NOT NULL CONSTRAINT ck_xss_amount CHECK (amount > 0),
    settled_by  BIGINT           NOT NULL,
    settled_at  DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_xss UNIQUE (schedule_id, dv_id)
);
GO

-- Penalties on late delivery (TOR 13.13, 13.14): computed from the approved rule, finalized by AP and approved before
-- the invoice's voucher is prepared; the voucher withholds it from what is paid.
CREATE TABLE ap.delivery_penalty (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_delivery_penalty PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_dp_public UNIQUE,
    invoice_id           BIGINT           NOT NULL CONSTRAINT fk_dp_invoice REFERENCES ap.supplier_invoice (id),
    computed_amount      DECIMAL(19,4)    NOT NULL CONSTRAINT ck_dp_computed CHECK (computed_amount >= 0),
    final_amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_dp_final CHECK (final_amount >= 0),
    computation_json     NVARCHAR(MAX)    NOT NULL,
    rule_version_id      UNIQUEIDENTIFIER NULL,
    reason               NVARCHAR(1000)   NULL,
    status               NVARCHAR(18)     NOT NULL CONSTRAINT ck_dp_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_dp_preparer REFERENCES iam.fas_user (id),
    prepared_at          DATETIME2(3)     NOT NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_dp_open ON ap.delivery_penalty (invoice_id) WHERE status <> 'REJECTED';

ALTER TABLE ap.disbursement_voucher ADD penalty_amount DECIMAL(19,4) NOT NULL CONSTRAINT df_dv_penalty DEFAULT 0,
    penalty_account NVARCHAR(50) NULL;
GO
-- what is paid is the gross less taxes withheld and the penalty
ALTER TABLE ap.disbursement_voucher DROP CONSTRAINT ck_dv_net;
ALTER TABLE ap.disbursement_voucher ADD CONSTRAINT ck_dv_net CHECK (net_amount = gross_amount - tax_amount - penalty_amount AND net_amount > 0),
    CONSTRAINT ck_dv_penalty CHECK (penalty_amount >= 0 AND (penalty_amount = 0 OR penalty_account IS NOT NULL));
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ap:rfp:create', 'accountspayable', N'Prepare Requests for Payment for an office and attach their supporting documents'),
    ('ap:rfp:read', 'accountspayable', N'View all Requests for Payment'),
    ('ap:rfp:approve', 'accountspayable', N'Approve Requests for Payment'),
    ('ap:schedule:manage', 'accountspayable', N'Prepare schedules of prepaid and accrued expenses, post their monthly entries and record settlements'),
    ('ap:schedule:read', 'accountspayable', N'View the schedules of prepaid and accrued expenses'),
    ('ap:schedule:approve', 'accountspayable', N'Approve schedules of prepaid and accrued expenses'),
    ('ap:penalty:approve', 'accountspayable', N'Approve the final late-delivery penalty of a supplier invoice');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('REQUISITIONER', 'ap:rfp:create'), ('AP_CLERK', 'ap:rfp:create'), ('AP_CLERK', 'ap:rfp:read'),
    ('AP_DEPARTMENT_MANAGER', 'ap:rfp:read'), ('AP_DEPARTMENT_MANAGER', 'ap:rfp:approve'), ('AP_DEPARTMENT_MANAGER', 'ap:penalty:approve'),
    ('CHIEF_ACCOUNTANT', 'ap:rfp:read'), ('AUDITOR', 'ap:rfp:read'),
    ('ACCOUNTANT', 'ap:schedule:manage'), ('ACCOUNTANT', 'ap:schedule:read'),
    ('CHIEF_ACCOUNTANT', 'ap:schedule:approve'), ('CHIEF_ACCOUNTANT', 'ap:schedule:read'),
    ('AP_CLERK', 'ap:schedule:read'), ('AUDITOR', 'ap:schedule:read'), ('CONTROLLER', 'ap:schedule:read')
) AS m (role_code, p) ON r.code = m.role_code;

-- the requisitioner picks the office and the accounts of a request
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r CROSS JOIN (VALUES ('org:unit:read'), ('acct:coa:read'), ('sup:supplier:read')) AS p (code)
WHERE r.code = 'REQUISITIONER'
  AND EXISTS (SELECT 1 FROM iam.permission x WHERE x.code = p.code)
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = p.code);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AP_RFP', N'Request for Payment', N'Approval of a Request for Payment before AP prepares its voucher', 0),
    (NEWID(), 'AP_SCHEDULE', N'Prepaid or accrued expense schedule', N'Approval of a schedule of prepaid or accrued expenses', 0),
    (NEWID(), 'AP_PENALTY', N'Late-delivery penalty', N'Approval of the final late-delivery penalty of a supplier invoice', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('AP_RFP', 'AP_SCHEDULE', 'AP_PENALTY');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('AP_RFP', N'Department approval', 'ap:rfp:approve'),
             ('AP_SCHEDULE', N'Chief Accountant approval', 'ap:schedule:approve'),
             ('AP_PENALTY', N'Department Manager approval', 'ap:penalty:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO's rule (RA 12009 IRR liquidated damages or as PCSO sets it), not seeded (CL-086).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.late-delivery-penalty', N'Penalty on late delivery: JSON {"ratePerDay" (fraction of the late delivery''s value per day late), "graceDays", "maxRatio" (cap as a fraction of the PO total)}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
