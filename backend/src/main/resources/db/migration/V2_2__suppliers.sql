-- Phase 2: supplier master (TOR 13.x, 15.x, 24.x; D §3 ap/supplier). Shared by AP, procurement and property.

CREATE SCHEMA sup;
GO

CREATE TABLE sup.supplier (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_supplier PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_supplier_public UNIQUE,
    code          NVARCHAR(30)     NOT NULL CONSTRAINT uq_supplier_code UNIQUE,
    name          NVARCHAR(300)    NOT NULL,                 -- registered name
    trade_name    NVARCHAR(300)    NULL,
    supplier_type NVARCHAR(20)     NOT NULL CONSTRAINT ck_supplier_type CHECK (supplier_type IN
                      ('INDIVIDUAL', 'SOLE_PROPRIETOR', 'PARTNERSHIP', 'CORPORATION', 'COOPERATIVE', 'GOVERNMENT', 'FOREIGN', 'OTHER')),
    tin           NVARCHAR(20)     NULL,                     -- digits only: 9-digit TIN + branch code
    vat_status    NVARCHAR(10)     NOT NULL CONSTRAINT ck_supplier_vat CHECK (vat_status IN ('VAT', 'NON_VAT', 'EXEMPT')),
    address       NVARCHAR(500)    NULL,
    contact_person NVARCHAR(200)   NULL,
    email         NVARCHAR(254)    NULL,
    phone         NVARCHAR(40)     NULL,
    fax           NVARCHAR(40)     NULL,
    payment_terms_days INT         NULL CONSTRAINT ck_supplier_terms CHECK (payment_terms_days BETWEEN 0 AND 365),
    account_group NVARCHAR(10)     NOT NULL CONSTRAINT ck_supplier_group CHECK (account_group IN ('REGULAR', 'ONE_TIME')), -- TOR 12.4
    tax_category  NVARCHAR(30)     NULL,                     -- TOR 12.6; categories are PCSO/BIR settings used by AP
    reconciliation_account NVARCHAR(50) NULL,                -- GL control account for this supplier's subledger (TOR 12.9)
    philgeps_no   NVARCHAR(40)     NULL,
    status        NVARCHAR(20)     NOT NULL CONSTRAINT ck_supplier_status CHECK (status IN ('ACTIVE', 'ON_HOLD', 'BLOCKED', 'INACTIVE')), -- TOR 12.1, 12.5
    status_reason NVARCHAR(1000)   NULL,
    created_at    DATETIME2(3)     NOT NULL,
    created_by    BIGINT           NULL,
    updated_at    DATETIME2(3)     NULL,
    row_version   BIGINT           NOT NULL
);
-- One supplier record per TIN + branch (duplicate vendor control).
CREATE UNIQUE INDEX uq_supplier_tin ON sup.supplier (tin) WHERE tin IS NOT NULL;
CREATE INDEX ix_supplier_name ON sup.supplier (name);

-- Bank accounts for payment (LDDAP/ADA, check). Changes are approved like any other supplier change.
CREATE TABLE sup.supplier_bank_account (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_supplier_bank PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_supplier_bank_public UNIQUE,
    supplier_id    BIGINT           NOT NULL CONSTRAINT fk_sba_supplier REFERENCES sup.supplier (id),
    bank_name      NVARCHAR(200)    NOT NULL,
    branch         NVARCHAR(200)    NULL,
    account_name   NVARCHAR(300)    NOT NULL,
    account_number NVARCHAR(40)     NOT NULL,
    active         BIT              NOT NULL,
    created_at     DATETIME2(3)     NOT NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT uq_sba UNIQUE (supplier_id, bank_name, account_number)
);

-- Proposed new suppliers and changes (details, bank accounts, status), applied only after approval.
CREATE TABLE sup.supplier_change (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_supplier_change PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_supplier_change_public UNIQUE,
    supplier_code   NVARCHAR(30)     NOT NULL,
    change_type     NVARCHAR(15)     NOT NULL CONSTRAINT ck_sc_type CHECK (change_type IN ('CREATE', 'DETAILS', 'BANK_ACCOUNT', 'STATUS')),
    payload_json    NVARCHAR(MAX)    NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_sc_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    reason          NVARCHAR(1000)   NOT NULL,
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_sc_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_sc_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE INDEX ix_sc_pending ON sup.supplier_change (supplier_code, status);

CREATE TABLE sup.supplier_status_history (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_supplier_status_history PRIMARY KEY,
    supplier_id BIGINT          NOT NULL CONSTRAINT fk_ssh_supplier REFERENCES sup.supplier (id),
    from_status NVARCHAR(20)    NULL,
    to_status   NVARCHAR(20)    NOT NULL,
    reason      NVARCHAR(1000)  NOT NULL,
    changed_by  BIGINT          NULL,
    changed_at  DATETIME2(3)    NOT NULL
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('sup:supplier:read', 'suppliers', N'View suppliers (bank account numbers masked)'),
    ('sup:supplier:manage', 'suppliers', N'Propose new suppliers and supplier changes'),
    ('sup:supplier:approve', 'suppliers', N'Approve suppliers and supplier changes');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'SUPPLIER_ADMIN', N'Supplier Maintenance', N'Proposes new suppliers, detail, bank and status changes.', 1, 0),
    (NEWID(), 'SUPPLIER_APPROVER', N'Supplier Approver', N'Approves supplier records and changes.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('SUPPLIER_ADMIN', 'sup:supplier:read'), ('SUPPLIER_ADMIN', 'sup:supplier:manage'), ('SUPPLIER_ADMIN', 'imp:job:upload'),
    ('SUPPLIER_APPROVER', 'sup:supplier:read'), ('SUPPLIER_APPROVER', 'sup:supplier:approve'), ('SUPPLIER_APPROVER', 'wf:delegation:create'),
    ('ACCOUNTANT', 'sup:supplier:read'), ('CHIEF_ACCOUNTANT', 'sup:supplier:read'), ('AUDITOR', 'sup:supplier:read')
) AS m (role_code, p) ON r.code = m.role_code;

-- Maintaining and approving suppliers conflict (vendor-master fraud control, SOD-06 pattern).
INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06',
       CASE WHEN a.id < b.id THEN a.id ELSE b.id END,
       CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Supplier Maintenance and Supplier Approver cannot be held by the same person'
FROM iam.role a, iam.role b WHERE a.code = 'SUPPLIER_ADMIN' AND b.code = 'SUPPLIER_APPROVER';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'SUPPLIER_CHANGE', N'Supplier change', N'New supplier, details, bank account or status change', 0),
    (NEWID(), 'IMPORT_SUPPLIERS', N'Supplier upload', N'Suppliers loaded from Excel/CSV', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_2',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('SUPPLIER_CHANGE', 'IMPORT_SUPPLIERS');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Supplier approval', 'sup:supplier:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type IN ('SUPPLIER_CHANGE', 'IMPORT_SUPPLIERS') AND v.version_no = 1;
