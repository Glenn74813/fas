-- Three-way match (TOR 13.2–13.4, 22.4.9): a supplier's invoice is entered against its PO and matched, line by line,
-- with what was ordered (PO) and what was accepted (IAR). A matched invoice is approved by the Department Manager
-- before its AP clearing entry posts (Dr goods received not invoiced / Cr AP clearing); a voucher then pays it,
-- clearing the AP clearing account without charging the budget again. Tolerances are PCSO's (CL-018), not seeded.

CREATE TABLE ap.supplier_invoice (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_supplier_invoice PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_sinv_public UNIQUE,
    supplier_id      BIGINT           NOT NULL CONSTRAINT fk_sinv_supplier REFERENCES sup.supplier (id),
    po_id            UNIQUEIDENTIFIER NOT NULL,                -- procurement.purchase_order.public_id
    po_no            NVARCHAR(60)     NOT NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_sinv_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_sinv_unit REFERENCES org.org_unit (id),
    invoice_no       NVARCHAR(60)     NOT NULL,
    invoice_date     DATE             NOT NULL,
    received_date    DATE             NOT NULL,                -- billing received by PCSO (ageing, TOR 13.12)
    stated_total     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_sinv_stated CHECK (stated_total > 0),
    total_amount     DECIMAL(19,4)    NOT NULL,                -- sum of the lines as matched
    receipt_amount   DECIMAL(19,4)    NOT NULL,                -- the matched receipts at PO price
    status           NVARCHAR(20)     NOT NULL CONSTRAINT ck_sinv_status CHECK (status IN
                         ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'VOUCHERED', 'PAID', 'REJECTED', 'CANCELLED')),
    match_status     NVARCHAR(10)     NULL CONSTRAINT ck_sinv_match CHECK (match_status IN ('MATCHED', 'EXCEPTION')),
    matched_at       DATETIME2(3)     NULL,
    tolerance_version_id UNIQUEIDENTIFIER NULL,                -- ap.match-tolerances version used, if any
    clearing_account NVARCHAR(50)     NULL,                    -- AP clearing account credited at approval
    journal_id       UNIQUEIDENTIFIER NULL,
    dv_id            BIGINT           NULL CONSTRAINT fk_sinv_dv REFERENCES ap.disbursement_voucher (id),
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    remarks          NVARCHAR(1000)   NULL,
    budget_acknowledgement NVARCHAR(1000) NULL,                -- soft budget warning accepted for a price variance
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_sinv_preparer REFERENCES iam.fas_user (id),
    created_at       DATETIME2(3)     NOT NULL,
    submitted_at     DATETIME2(3)     NULL,
    decided_by       BIGINT           NULL,
    decided_at       DATETIME2(3)     NULL,
    decision_reason  NVARCHAR(1000)   NULL,
    row_version      BIGINT           NOT NULL,
    CONSTRAINT ck_sinv_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
-- the same supplier invoice cannot be entered twice (a rejected or cancelled one frees its number)
CREATE UNIQUE INDEX uq_sinv_invoice ON ap.supplier_invoice (supplier_id, invoice_no) WHERE status <> 'REJECTED' AND status <> 'CANCELLED';
CREATE INDEX ix_sinv_po ON ap.supplier_invoice (po_id, status);
CREATE INDEX ix_sinv_status ON ap.supplier_invoice (status, match_status);

CREATE TABLE ap.supplier_invoice_line (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_sinv_line PRIMARY KEY,
    invoice_id     BIGINT           NOT NULL CONSTRAINT fk_sinvl_invoice REFERENCES ap.supplier_invoice (id),
    line_no        INT              NOT NULL,
    po_line_id     BIGINT           NOT NULL,                  -- procurement.po_line.id
    description    NVARCHAR(1000)   NOT NULL,
    quantity       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_sinvl_qty CHECK (quantity > 0),
    unit_price     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_sinvl_price CHECK (unit_price >= 0),
    amount         DECIMAL(19,4)    NOT NULL,                  -- payable for the line
    po_unit_price  DECIMAL(19,4)    NOT NULL,
    receipt_amount DECIMAL(19,4)    NOT NULL,                  -- matched receipts at PO price
    variance       DECIMAL(19,4)    NOT NULL,                  -- amount - receipt_amount (price variance within tolerance)
    budget_line_id UNIQUEIDENTIFIER NULL,                      -- the PO line's budget line
    budget_account NVARCHAR(50)     NULL,
    charged_org_unit UNIQUEIDENTIFIER NULL,
    CONSTRAINT uq_sinvl UNIQUE (invoice_id, line_no)
);

-- which receipts (accepted IAR lines) each invoice line pays for
CREATE TABLE ap.invoice_receipt (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_invoice_receipt PRIMARY KEY,
    invoice_line_id BIGINT          NOT NULL CONSTRAINT fk_ir_line REFERENCES ap.supplier_invoice_line (id),
    iar_line_id     BIGINT          NOT NULL,                  -- inv.iar_line.id
    iar_no          NVARCHAR(60)    NOT NULL,
    dr_no           NVARCHAR(60)    NOT NULL,
    org_unit_id     UNIQUEIDENTIFIER NOT NULL,                 -- office the receipt's suspense entry was posted to
    quantity        DECIMAL(19,4)   NOT NULL CONSTRAINT ck_ir_qty CHECK (quantity > 0),
    amount          DECIMAL(19,4)   NOT NULL CONSTRAINT ck_ir_amount CHECK (amount >= 0)
);
CREATE INDEX ix_invoice_receipt_iar ON ap.invoice_receipt (iar_line_id);

-- the exception report (TOR 13.3, 22.4.9): why an invoice does not match, as of its last matching
CREATE TABLE ap.match_exception (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_match_exception PRIMARY KEY,
    invoice_id  BIGINT          NOT NULL CONSTRAINT fk_mx_invoice REFERENCES ap.supplier_invoice (id),
    line_no     INT             NULL,
    code        NVARCHAR(40)    NOT NULL,
    message     NVARCHAR(1000)  NOT NULL
);

-- a voucher that pays a matched invoice; its lines debit AP clearing and were charged to the budget at receipt
ALTER TABLE ap.disbursement_voucher ADD invoice_id BIGINT NULL CONSTRAINT fk_dv_invoice REFERENCES ap.supplier_invoice (id);
ALTER TABLE ap.dv_line ADD pre_charged BIT NOT NULL CONSTRAINT df_dvl_pre_charged DEFAULT 0;
GO
CREATE UNIQUE INDEX uq_dv_invoice ON ap.disbursement_voucher (invoice_id)
    WHERE invoice_id IS NOT NULL AND status <> 'CANCELLED' AND status <> 'REJECTED';

INSERT INTO iam.permission (code, module, description) VALUES
    ('ap:invoice:create', 'accountspayable', N'Enter supplier invoices against purchase orders and run the three-way match'),
    ('ap:match:approve', 'accountspayable', N'Approve matched AP clearing entries (Department Manager, TOR 13.3)');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'AP_DEPARTMENT_MANAGER', N'Department Manager (AP)', N'Approves matched supplier invoices before their AP clearing entry posts.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('AP_CLERK', 'ap:invoice:create'), ('AP_CLERK', 'proc:read'), ('AP_CLERK', 'inv:read'),
    ('AP_DEPARTMENT_MANAGER', 'ap:dv:read'), ('AP_DEPARTMENT_MANAGER', 'ap:match:approve'), ('AP_DEPARTMENT_MANAGER', 'proc:read'),
    ('AP_DEPARTMENT_MANAGER', 'inv:read'), ('AP_DEPARTMENT_MANAGER', 'sup:supplier:read'), ('AP_DEPARTMENT_MANAGER', 'org:unit:read')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-04', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('AP_CLERK', 'AP_DEPARTMENT_MANAGER', N'Invoice preparer and the manager approving the match cannot be the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AP_MATCH', N'Matched supplier invoice', N'Department Manager approval of a matched invoice before its AP clearing entry posts (TOR 13.3)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_2',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'AP_MATCH';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Department Manager approval', 'ap:match:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'AP_MATCH' AND v.version_no = 1;

-- PCSO's three-way match tolerances (CL-018), not seeded: without an approved version, prices must match the PO exactly.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.match-tolerances', N'Three-way match tolerances: JSON {"priceAmount": pesos per unit, "pricePercent": percent of the PO price, "totalAmount": pesos between the stated total and the matched lines}. A price difference must be within every price limit given; with none, prices must equal the PO''s; without totalAmount totals must agree. Quantities above what was accepted are never tolerated.',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
