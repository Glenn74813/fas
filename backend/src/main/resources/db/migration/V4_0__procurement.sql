-- Phase 4: procurement (TOR 24) — purchase requests feeding budget pre-commitment, canvass and award, purchase orders
-- feeding commitment. Approval levels are workflow definitions PCSO configures (up to five, CL-016); number formats and
-- PR categories are approved settings. Delivery, inspection and acceptance come with inventory receiving.

CREATE SCHEMA procurement;
GO

-- Purchase requests (TOR 24.1). Lines may charge different offices' budgets (bulk procurement, TOR 24.1.7).
CREATE TABLE procurement.purchase_request (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_purchase_request PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pr_public UNIQUE,
    pr_no                NVARCHAR(60)     NULL,                -- assigned on first submission (TOR 24.1.2)
    number_allocation_id UNIQUEIDENTIFIER NULL,
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_pr_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_pr_unit REFERENCES org.org_unit (id),
    category             NVARCHAR(30)     NULL,                -- PCSO's PR categories for reports (TOR 24.1.4)
    purpose              NVARCHAR(1000)   NOT NULL,
    required_by          DATE             NULL,
    pr_date              DATE             NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_pr_status CHECK (status IN
                             ('DRAFT', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'COMPLETED')),
    budget_acknowledgement NVARCHAR(1000) NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_pr_no ON procurement.purchase_request (pr_no) WHERE pr_no IS NOT NULL;
CREATE INDEX ix_pr_status ON procurement.purchase_request (status, pr_date);

CREATE TABLE procurement.pr_line (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_pr_line PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_prl_public UNIQUE,
    pr_id           BIGINT           NOT NULL CONSTRAINT fk_prl_pr REFERENCES procurement.purchase_request (id),
    line_no         INT              NOT NULL,
    org_unit_id     BIGINT           NOT NULL CONSTRAINT fk_prl_unit REFERENCES org.org_unit (id),   -- office whose budget is charged
    account_code    NVARCHAR(50)     NOT NULL,
    item_code       NVARCHAR(50)     NULL,
    description     NVARCHAR(1000)   NOT NULL,
    unit            NVARCHAR(30)     NOT NULL,
    quantity        DECIMAL(19,4)    NOT NULL CONSTRAINT ck_prl_qty CHECK (quantity > 0),
    unit_cost       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_prl_cost CHECK (unit_cost > 0),   -- estimate
    amount          DECIMAL(19,4)    NOT NULL,
    ordered_qty     DECIMAL(19,4)    NOT NULL,      -- on purchase orders submitted or approved
    cancelled_qty   DECIMAL(19,4)    NOT NULL,      -- no longer to be ordered (cancelled PR remainder or cancelled PO)
    pre_committed   DECIMAL(19,4)    NOT NULL,      -- budget still pre-committed for this line
    budget_line_id  UNIQUEIDENTIFIER NULL,
    awarded_supplier_id BIGINT       NULL CONSTRAINT fk_prl_award REFERENCES sup.supplier (id),
    awarded_price   DECIMAL(19,4)    NULL,
    award_reason    NVARCHAR(1000)   NULL,
    awarded_by      BIGINT           NULL,
    awarded_at      DATETIME2(3)     NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_prl_balance CHECK (ordered_qty >= 0 AND cancelled_qty >= 0 AND ordered_qty + cancelled_qty <= quantity),
    CONSTRAINT uq_prl_line UNIQUE (pr_id, line_no)
);

-- Price quotations from prospective suppliers, for the summary of canvass (TOR 24.2.4, 24.2.8, 24.2.9).
CREATE TABLE procurement.quotation (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_quotation PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_quote_public UNIQUE,
    pr_line_id    BIGINT           NOT NULL CONSTRAINT fk_quote_line REFERENCES procurement.pr_line (id),
    supplier_id   BIGINT           NOT NULL CONSTRAINT fk_quote_supplier REFERENCES sup.supplier (id),
    unit_price    DECIMAL(19,4)    NOT NULL CONSTRAINT ck_quote_price CHECK (unit_price > 0),
    delivery_days INT              NULL,
    remarks       NVARCHAR(500)    NULL,
    recorded_by   BIGINT           NOT NULL,
    recorded_at   DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL,
    CONSTRAINT uq_quote UNIQUE (pr_line_id, supplier_id)
);

-- Purchase orders (TOR 24.2), from awarded PR lines of one or more approved PRs.
CREATE TABLE procurement.purchase_order (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_purchase_order PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_po_public UNIQUE,
    po_no                NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    supplier_id          BIGINT           NOT NULL CONSTRAINT fk_po_supplier REFERENCES sup.supplier (id),
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_po_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_po_unit REFERENCES org.org_unit (id),
    po_date              DATE             NOT NULL,
    expected_delivery    DATE             NOT NULL,
    delivery_place       NVARCHAR(500)    NULL,
    payment_terms        NVARCHAR(200)    NULL,
    status               NVARCHAR(18)     NOT NULL CONSTRAINT ck_po_status CHECK (status IN
                             ('DRAFT', 'PENDING', 'APPROVED', 'PARTIALLY_SERVED', 'SERVED', 'REJECTED', 'CANCEL_PENDING', 'CANCELLED')),
    total_amount         DECIMAL(19,4)    NOT NULL,
    budget_acknowledgement NVARCHAR(1000) NULL,
    prepared_by          BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    cancel_reason        NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_po_no ON procurement.purchase_order (po_no) WHERE po_no IS NOT NULL;
CREATE INDEX ix_po_status ON procurement.purchase_order (status, expected_delivery);

CREATE TABLE procurement.po_line (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_po_line PRIMARY KEY,
    po_id          BIGINT           NOT NULL CONSTRAINT fk_pol_po REFERENCES procurement.purchase_order (id),
    line_no        INT              NOT NULL,
    pr_line_id     BIGINT           NOT NULL CONSTRAINT fk_pol_prl REFERENCES procurement.pr_line (id),
    description    NVARCHAR(1000)   NOT NULL,
    unit           NVARCHAR(30)     NOT NULL,
    quantity       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pol_qty CHECK (quantity > 0),
    unit_price     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pol_price CHECK (unit_price > 0),
    amount         DECIMAL(19,4)    NOT NULL,
    delivered_qty  DECIMAL(19,4)    NOT NULL,     -- from inspection and acceptance (inventory receiving)
    budget_line_id UNIQUEIDENTIFIER NULL,
    CONSTRAINT ck_pol_delivered CHECK (delivered_qty >= 0 AND delivered_qty <= quantity)
);

-- Files attached as the basis of a PR or PO (TOR 24.1.6, 24.2.11, 24.4); the documents module validates and scans them.
CREATE TABLE procurement.attachment (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_proc_attachment PRIMARY KEY,
    owner_kind    NVARCHAR(2)      NOT NULL CONSTRAINT ck_patt_kind CHECK (owner_kind IN ('PR', 'PO')),
    owner_id      BIGINT           NOT NULL,
    attachment_id UNIQUEIDENTIFIER NOT NULL,
    file_name     NVARCHAR(255)    NOT NULL,
    uploaded_by   BIGINT           NOT NULL,
    uploaded_at   DATETIME2(3)     NOT NULL
);
CREATE INDEX ix_patt_owner ON procurement.attachment (owner_kind, owner_id);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('proc:read', 'procurement', N'View purchase requests, canvasses and purchase orders'),
    ('proc:pr:create', 'procurement', N'Prepare and submit purchase requests'),
    ('proc:pr:approve', 'procurement', N'Approve purchase requests; cancel the unordered remainder of an approved PR'),
    ('proc:canvass:manage', 'procurement', N'Record supplier quotations and award PR lines'),
    ('proc:po:create', 'procurement', N'Prepare and submit purchase orders; request their cancellation'),
    ('proc:po:approve', 'procurement', N'Approve purchase orders and their cancellation');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'REQUISITIONER', N'Requisitioner', N'Prepares purchase requests for an office.', 1, 0),
    (NEWID(), 'PROCUREMENT_OFFICER', N'Procurement Officer', N'Canvasses suppliers, awards and prepares purchase orders.', 1, 0),
    (NEWID(), 'PROCUREMENT_APPROVER', N'Procurement Approver', N'Approves purchase requests and purchase orders.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('REQUISITIONER', 'proc:read'), ('REQUISITIONER', 'proc:pr:create'), ('REQUISITIONER', 'acct:coa:read'),
    ('PROCUREMENT_OFFICER', 'proc:read'), ('PROCUREMENT_OFFICER', 'proc:canvass:manage'), ('PROCUREMENT_OFFICER', 'proc:po:create'),
    ('PROCUREMENT_OFFICER', 'sup:supplier:read'),
    ('PROCUREMENT_APPROVER', 'proc:read'), ('PROCUREMENT_APPROVER', 'proc:pr:approve'), ('PROCUREMENT_APPROVER', 'proc:po:approve'),
    ('PROCUREMENT_APPROVER', 'sup:supplier:read'),
    ('BUDGET_OFFICER', 'proc:read'), ('CHIEF_ACCOUNTANT', 'proc:read'), ('AUDITOR', 'proc:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('REQUISITIONER', 'PROCUREMENT_APPROVER', N'Requisitioner and Procurement Approver cannot be held by the same person'),
             ('PROCUREMENT_OFFICER', 'PROCUREMENT_APPROVER', N'Procurement Officer and Procurement Approver cannot be held by the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'PROC_PR', N'Purchase request', N'Approval of a purchase request; PCSO sets up to five levels by amount (TOR 24.1.3, CL-016)', 0),
    (NEWID(), 'PROC_PO', N'Purchase order', N'Approval of a purchase order; PCSO sets up to five levels by item, amount and class (TOR 24.2.2, CL-016)', 0),
    (NEWID(), 'PROC_PO_CANCEL', N'Purchase order cancellation', N'Cancelling an approved, undelivered purchase order', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('PROC_PR', 'PROC_PO', 'PROC_PO_CANCEL');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('PROC_PR', N'PR approval', 'proc:pr:approve'),
             ('PROC_PO', N'PO approval', 'proc:po:approve'),
             ('PROC_PO_CANCEL', N'PO cancellation approval', 'proc:po:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('proc.pr-categories', N'Purchase request categories for reports (TOR 24.1.4): JSON list of {code, name}', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
