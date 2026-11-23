-- Billing and e-invoicing (TOR 26): customers, approved templates, billing statements (e-bills) with taxes from
-- PCSO's table, customer payments applied to charges by priority, e-invoices / e-acknowledgement receipts with
-- system-controlled numbers, and the queue of documents for BIR's Electronic Invoicing System (EIS). BIR formats,
-- endpoints and credentials are not available yet (CL-023): the queue holds what it cannot send.
CREATE SCHEMA bill;
GO

CREATE TABLE bill.customer (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bill_customer PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bcust_public UNIQUE,
    customer_no   NVARCHAR(30)     NOT NULL CONSTRAINT uq_bcust_no UNIQUE,
    name          NVARCHAR(300)    NOT NULL,
    tin           NVARCHAR(20)     NULL,
    address       NVARCHAR(500)    NULL,
    email         NVARCHAR(200)    NULL,
    phone         NVARCHAR(50)     NULL,
    customer_type NVARCHAR(12)     NOT NULL CONSTRAINT ck_bcust_type CHECK (customer_type IN ('INDIVIDUAL', 'CORPORATION', 'GOVERNMENT')),
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_bcust_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at    DATETIME2(3)     NOT NULL,
    updated_at    DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL
);
CREATE INDEX ix_bcust_name ON bill.customer (name);

-- Layouts for bills, e-invoices and e-acknowledgement receipts; used only once approved (TOR 26.2.2, 26.3.2).
CREATE TABLE bill.template (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bill_template PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_btpl_public UNIQUE,
    kind               NVARCHAR(10)     NOT NULL CONSTRAINT ck_btpl_kind CHECK (kind IN ('BILL', 'E_INVOICE', 'E_RECEIPT')),
    name               NVARCHAR(200)    NOT NULL,
    layout             NVARCHAR(MAX)    NOT NULL,      -- JSON: title, header and footer lines, optional fields shown
    logo_attachment_id UNIQUEIDENTIFIER NULL,
    status             NVARCHAR(10)     NOT NULL CONSTRAINT ck_btpl_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'RETIRED')),
    requested_by       BIGINT           NOT NULL CONSTRAINT fk_btpl_req REFERENCES iam.fas_user (id),
    decided_by         BIGINT           NULL,
    decision_reason    NVARCHAR(1000)   NULL,
    created_at         DATETIME2(3)     NOT NULL,
    row_version        BIGINT           NOT NULL,
    CONSTRAINT ck_btpl_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- A billing statement (e-bill) (TOR 26.2.1).
CREATE TABLE bill.billing_statement (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bill_statement PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bill_public UNIQUE,
    bill_no              NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    customer_id          BIGINT           NOT NULL CONSTRAINT fk_bill_customer REFERENCES bill.customer (id),
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_bill_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_bill_unit REFERENCES org.org_unit (id),
    bill_date            DATE             NOT NULL,
    due_date             DATE             NOT NULL,
    particulars          NVARCHAR(1000)   NOT NULL,
    template_id          BIGINT           NULL CONSTRAINT fk_bill_template REFERENCES bill.template (id),
    source_module        NVARCHAR(40)     NULL,          -- generated from another module (TOR 26.2.1.1)
    source_ref           NVARCHAR(100)    NULL,
    net_total            DECIMAL(19,4)    NOT NULL,
    discount_total       DECIMAL(19,4)    NOT NULL,
    tax_total            DECIMAL(19,4)    NOT NULL,
    total                DECIMAL(19,4)    NOT NULL,
    paid                 DECIMAL(19,4)    NOT NULL,
    status               NVARCHAR(16)     NOT NULL CONSTRAINT ck_bill_status CHECK (status IN
                             ('DRAFT', 'FINALIZED', 'SENT', 'PARTIALLY_PAID', 'PAID', 'CANCEL_PENDING', 'CANCELLED')),
    tax_version_id       UNIQUEIDENTIFIER NULL,
    journal_id           UNIQUEIDENTIFIER NULL,
    cancel_journal_id    UNIQUEIDENTIFIER NULL,
    cancel_reason        NVARCHAR(1000)   NULL,
    sent_to              NVARCHAR(200)    NULL,
    sent_at              DATETIME2(3)     NULL,
    last_reminded_on     DATE             NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_bill_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    finalized_at         DATETIME2(3)     NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_bill_paid CHECK (paid >= 0 AND paid <= total),
    CONSTRAINT ck_bill_due CHECK (due_date >= bill_date)
);
CREATE UNIQUE INDEX uq_bill_no ON bill.billing_statement (bill_no) WHERE bill_no IS NOT NULL;
CREATE UNIQUE INDEX uq_bill_source ON bill.billing_statement (source_module, source_ref) WHERE source_ref IS NOT NULL AND status <> 'CANCELLED';
CREATE INDEX ix_bill_customer ON bill.billing_statement (customer_id, status);

CREATE TABLE bill.billing_line (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_bill_line PRIMARY KEY,
    bill_id      BIGINT          NOT NULL CONSTRAINT fk_bline_bill REFERENCES bill.billing_statement (id),
    line_no      INT             NOT NULL,
    kind         NVARCHAR(8)     NOT NULL CONSTRAINT ck_bline_kind CHECK (kind IN ('ITEM', 'SHIPPING')),
    component    NVARCHAR(10)    NOT NULL CONSTRAINT ck_bline_comp CHECK (component IN ('PRINCIPAL', 'INTEREST', 'PENALTY')),
    revenue_code NVARCHAR(30)    NOT NULL,      -- subtype of the BILLING/REVENUE posting rule
    description  NVARCHAR(1000)  NOT NULL,
    quantity     DECIMAL(19,4)   NOT NULL CONSTRAINT ck_bline_qty CHECK (quantity > 0),
    unit_price   DECIMAL(19,4)   NOT NULL CONSTRAINT ck_bline_price CHECK (unit_price >= 0),
    discount     DECIMAL(19,4)   NOT NULL CONSTRAINT ck_bline_disc CHECK (discount >= 0),
    tax_code     NVARCHAR(30)    NULL,
    tax_rate     DECIMAL(9,6)    NULL,
    net_amount   DECIMAL(19,4)   NOT NULL,
    tax_amount   DECIMAL(19,4)   NOT NULL,
    total        DECIMAL(19,4)   NOT NULL,
    paid         DECIMAL(19,4)   NOT NULL,
    CONSTRAINT uq_bline UNIQUE (bill_id, line_no),
    CONSTRAINT ck_bline_paid CHECK (paid >= 0 AND paid <= total)
);

-- A customer's payment (TOR 26.1, 26.6, 26.7), applied to charges of one or more bills.
CREATE TABLE bill.payment (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bill_payment PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bpay_public UNIQUE,
    customer_id     BIGINT           NOT NULL CONSTRAINT fk_bpay_customer REFERENCES bill.customer (id),
    fund_code       NVARCHAR(30)     NOT NULL,
    org_unit_id     BIGINT           NOT NULL CONSTRAINT fk_bpay_unit REFERENCES org.org_unit (id),
    payment_date    DATE             NOT NULL,
    method          NVARCHAR(16)     NOT NULL CONSTRAINT ck_bpay_method CHECK (method IN
                        ('CASH', 'CHECK', 'CREDIT_CARD', 'DEBIT_CARD', 'BANK_TRANSFER', 'DIRECT_DEBIT', 'EFT', 'E_WALLET', 'ONLINE', 'MIXED')),
    reference_no    NVARCHAR(100)    NULL,
    amount          DECIMAL(19,4)    NOT NULL CONSTRAINT ck_bpay_amount CHECK (amount > 0),
    unapplied       DECIMAL(19,4)    NOT NULL,
    priority        NVARCHAR(100)    NOT NULL,      -- the order the charges were paid in, e.g. PENALTY,INTEREST,PRINCIPAL
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_bpay_status CHECK (status IN ('RECORDED', 'VOID_PENDING', 'VOIDED')),
    void_reason     NVARCHAR(1000)   NULL,
    journal_id      UNIQUEIDENTIFIER NULL,
    void_journal_id UNIQUEIDENTIFIER NULL,
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_bpay_preparer REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_bpay_unapplied CHECK (unapplied >= 0 AND unapplied <= amount)
);
CREATE INDEX ix_bpay_customer ON bill.payment (customer_id, payment_date);

CREATE TABLE bill.payment_application (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_bpay_app PRIMARY KEY,
    payment_id   BIGINT          NOT NULL CONSTRAINT fk_bapp_payment REFERENCES bill.payment (id),
    bill_line_id BIGINT          NOT NULL CONSTRAINT fk_bapp_line REFERENCES bill.billing_line (id),
    bill_id      BIGINT          NOT NULL CONSTRAINT fk_bapp_bill REFERENCES bill.billing_statement (id),
    amount       DECIMAL(19,4)   NOT NULL CONSTRAINT ck_bapp_amount CHECK (amount > 0)
);
CREATE INDEX ix_bapp_bill ON bill.payment_application (bill_id);

-- E-invoices and e-acknowledgement receipts (TOR 26.3), numbered gap-free; a voided one keeps its number.
CREATE TABLE bill.e_document (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_edoc PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_edoc_public UNIQUE,
    kind                 NVARCHAR(10)     NOT NULL CONSTRAINT ck_edoc_kind CHECK (kind IN ('E_INVOICE', 'E_RECEIPT')),
    doc_no               NVARCHAR(60)     NOT NULL,
    number_allocation_id UNIQUEIDENTIFIER NOT NULL,
    customer_id          BIGINT           NOT NULL CONSTRAINT fk_edoc_customer REFERENCES bill.customer (id),
    payment_id           BIGINT           NOT NULL CONSTRAINT fk_edoc_payment REFERENCES bill.payment (id),
    template_id          BIGINT           NOT NULL CONSTRAINT fk_edoc_template REFERENCES bill.template (id),
    issue_date           DATE             NOT NULL,
    total                DECIMAL(19,4)    NOT NULL,
    tax_total            DECIMAL(19,4)    NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_edoc_status CHECK (status IN ('ISSUED', 'VOIDED')),
    void_reason          NVARCHAR(1000)   NULL,
    voided_at            DATETIME2(3)     NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_edoc_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_edoc_no ON bill.e_document (kind, doc_no);
CREATE UNIQUE INDEX uq_edoc_payment ON bill.e_document (payment_id);

-- Documents for BIR EIS (TOR 26.4): one submission per document, retried until acknowledged.
CREATE TABLE bill.eis_submission (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_eis_sub PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_eis_public UNIQUE,
    doc_type        NVARCHAR(10)     NOT NULL CONSTRAINT ck_eis_doc CHECK (doc_type IN ('BILL', 'E_INVOICE', 'E_RECEIPT')),
    doc_public_id   UNIQUEIDENTIFIER NOT NULL,
    doc_no          NVARCHAR(60)     NOT NULL,
    event           NVARCHAR(10)     NOT NULL CONSTRAINT ck_eis_event CHECK (event IN ('ISSUE', 'CANCEL')),
    payload         NVARCHAR(MAX)    NOT NULL,
    payload_sha256  NVARCHAR(64)     NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_eis_status CHECK (status IN ('QUEUED', 'HELD', 'SENT', 'ACCEPTED', 'REJECTED', 'FAILED')),
    attempts        INT              NOT NULL,
    next_attempt_at DATETIME2(3)     NULL,
    last_error      NVARCHAR(2000)   NULL,
    ack_ref         NVARCHAR(200)    NULL,
    created_at      DATETIME2(3)     NOT NULL,
    updated_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT uq_eis_doc UNIQUE (doc_type, doc_public_id, event)
);
CREATE INDEX ix_eis_due ON bill.eis_submission (status, next_attempt_at);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('bill:read', 'billing', N'View customers, bills, payments, e-invoices and receipts, and billing reports'),
    ('bill:customer:manage', 'billing', N'Keep the customer master'),
    ('bill:bill:create', 'billing', N'Prepare, finalize and send billing statements; request cancellations'),
    ('bill:payment:record', 'billing', N'Record customer payments and issue e-invoices / e-acknowledgement receipts'),
    ('bill:cancel:approve', 'billing', N'Approve the cancellation of bills and the voiding of payments and e-documents'),
    ('bill:template:manage', 'billing', N'Prepare billing, e-invoice and e-receipt templates'),
    ('bill:template:approve', 'billing', N'Approve templates (TOR 26.2.2.2, 26.3.2.2)'),
    ('bill:eis:admin', 'billing', N'Watch and release the BIR EIS submission queue');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'BILLING_OFFICER', N'Billing Officer', N'Keeps customers, prepares and sends bills, records payments and issues e-invoices / e-receipts.', 1, 0),
    (NEWID(), 'BILLING_SUPERVISOR', N'Billing Supervisor', N'Approves templates and cancellations; watches the BIR EIS queue.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('BILLING_OFFICER', 'bill:read'), ('BILLING_OFFICER', 'bill:customer:manage'), ('BILLING_OFFICER', 'bill:bill:create'),
    ('BILLING_OFFICER', 'bill:payment:record'), ('BILLING_OFFICER', 'bill:template:manage'), ('BILLING_OFFICER', 'org:unit:read'),
    ('BILLING_SUPERVISOR', 'bill:read'), ('BILLING_SUPERVISOR', 'bill:cancel:approve'), ('BILLING_SUPERVISOR', 'bill:template:approve'),
    ('BILLING_SUPERVISOR', 'bill:eis:admin'),
    ('AUDITOR', 'bill:read'), ('ACCOUNTANT', 'bill:read'), ('CHIEF_ACCOUNTANT', 'bill:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('BILLING_OFFICER', 'BILLING_SUPERVISOR', N'Billing Officer and Billing Supervisor cannot be held by the same person')) AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BILL_TEMPLATE', N'Billing template', N'A bill, e-invoice or e-receipt template (TOR 26.2.2.2, 26.3.2.2)', 0),
    (NEWID(), 'BILL_CANCEL', N'Billing cancellation', N'Cancelling a finalized bill, or voiding a payment with its e-invoice / e-receipt', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_5',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('BILL_TEMPLATE', 'BILL_CANCEL');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('BILL_TEMPLATE', N'Template approval', 'bill:template:approve'),
             ('BILL_CANCEL', N'Cancellation approval', 'bill:cancel:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO/BIR settings, not seeded.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bill.tax-rates', N'Taxes on bills: JSON list of {"code", "name", "rate" (e.g. 0.12), "inclusive" (prices include the tax)}', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bill.payment-priority', N'Default order in which a payment settles charges: JSON list of PRINCIPAL, INTEREST, PENALTY', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bill.seller', N'PCSO as seller on e-documents: JSON {"tin", "name", "address", "branchCode"} as registered with BIR', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bill.eis-realtime', N'Send e-bills and e-invoices / e-receipts to BIR EIS as soon as they are finalized (true) or hold them (false)', 'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bill.eis-mandatory', N'BIR real-time reporting is mandatory for PCSO: when true, bill.eis-realtime cannot be set to false (TOR 26.4.1.4)', 'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL);
