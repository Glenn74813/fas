-- Property, plant and equipment and semi-expendable property (TOR 22): classes, the property register with its
-- history (property cards), accountability on PAR/ICS, transfers and returns, monthly depreciation and disposal.
-- Useful lives, residual values, the depreciation start rule, disposal modes, number formats and accounts are PCSO's
-- (GAM, COA), not seeded.
CREATE SCHEMA fa;
GO

-- An asset class: PPE (capitalised and depreciated) or semi-expendable (expensed when issued on an ICS).
CREATE TABLE fa.asset_class (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_asset_class PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_aclass_public UNIQUE,
    code               NVARCHAR(30)     NOT NULL CONSTRAINT uq_aclass_code UNIQUE,   -- also the subtype of the FA posting rules
    name               NVARCHAR(200)    NOT NULL,
    kind               NVARCHAR(16)     NOT NULL CONSTRAINT ck_aclass_kind CHECK (kind IN ('PPE', 'SEMI_EXPENDABLE')),
    useful_life_months INT              NULL,
    residual_percent   DECIMAL(9,4)     NULL,
    status             NVARCHAR(10)     NOT NULL CONSTRAINT ck_aclass_status CHECK (status IN ('PENDING', 'ACTIVE', 'REJECTED', 'INACTIVE')),
    requested_by       BIGINT           NOT NULL CONSTRAINT fk_aclass_req REFERENCES iam.fas_user (id),
    decided_by         BIGINT           NULL,
    decision_reason    NVARCHAR(1000)   NULL,
    created_at         DATETIME2(3)     NOT NULL,
    row_version        BIGINT           NOT NULL,
    CONSTRAINT ck_aclass_ppe CHECK (kind <> 'PPE' OR (useful_life_months > 0 AND residual_percent >= 0 AND residual_percent < 100)),
    CONSTRAINT ck_aclass_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- The property register: one row per asset (TOR 22.1.2, 22.4.4).
CREATE TABLE fa.asset (
    id                       BIGINT IDENTITY  NOT NULL CONSTRAINT pk_asset PRIMARY KEY,
    public_id                UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_asset_public UNIQUE,
    property_no              NVARCHAR(60)     NULL,             -- TOR 22.4.13; assigned when the asset is registered
    number_allocation_id     UNIQUEIDENTIFIER NULL,
    class_id                 BIGINT           NOT NULL CONSTRAINT fk_asset_class REFERENCES fa.asset_class (id),
    description              NVARCHAR(1000)   NOT NULL,
    model                    NVARCHAR(200)    NULL,
    serial_no                NVARCHAR(100)    NULL,
    unit                     NVARCHAR(30)     NOT NULL,
    acquisition_cost         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_asset_cost CHECK (acquisition_cost >= 0),
    acquisition_date         DATE             NOT NULL,
    residual_value           DECIMAL(19,4)    NOT NULL,
    useful_life_months       INT              NULL,
    depreciation_start       DATE             NULL,             -- first month depreciated (PPE)
    accumulated_depreciation DECIMAL(19,4)    NOT NULL,
    depreciated_through      DATE             NULL,             -- last month end depreciated
    fund_code                NVARCHAR(30)     NOT NULL CONSTRAINT fk_asset_fund REFERENCES org.fund (code),
    org_unit_id              BIGINT           NOT NULL CONSTRAINT fk_asset_unit REFERENCES org.org_unit (id),  -- office accountable (responsibility code)
    location                 NVARCHAR(300)    NULL,
    supplier_id              BIGINT           NULL CONSTRAINT fk_asset_supplier REFERENCES sup.supplier (id),
    po_no                    NVARCHAR(60)     NULL,
    iar_no                   NVARCHAR(60)     NULL,
    iar_line_id              BIGINT           NULL,
    dr_no                    NVARCHAR(60)     NULL,
    invoice_no               NVARCHAR(60)     NULL,
    warranty_until           DATE             NULL,
    insurance_policy_no      NVARCHAR(100)    NULL,
    insurance_company        NVARCHAR(200)    NULL,
    insurance_amount         DECIMAL(19,4)    NULL,
    insurance_from           DATE             NULL,
    insurance_to             DATE             NULL,
    source                   NVARCHAR(10)     NOT NULL CONSTRAINT ck_asset_source CHECK (source IN ('IAR', 'OPENING')),
    status                   NVARCHAR(14)     NOT NULL CONSTRAINT ck_asset_status CHECK (status IN
                                 ('PENDING', 'IN_STORAGE', 'ISSUED', 'FOR_REPAIR', 'UNSERVICEABLE', 'LOST', 'STOLEN', 'DAMAGED', 'DESTROYED',
                                  'DISPOSED', 'REJECTED')),
    custodian_id             BIGINT           NULL,             -- ar.employee.id holding it on a PAR/ICS
    accountability_id        BIGINT           NULL,             -- the PAR/ICS it is on
    expensed                 BIT              NOT NULL,         -- semi-expendable charged to expense on its ICS
    registered_by            BIGINT           NOT NULL CONSTRAINT fk_asset_reg REFERENCES iam.fas_user (id),
    created_at               DATETIME2(3)     NOT NULL,
    decided_by               BIGINT           NULL,
    row_version              BIGINT           NOT NULL,
    CONSTRAINT ck_asset_residual CHECK (residual_value >= 0 AND residual_value <= acquisition_cost),
    CONSTRAINT ck_asset_accum CHECK (accumulated_depreciation >= 0 AND accumulated_depreciation <= acquisition_cost - residual_value)
);
CREATE UNIQUE INDEX uq_asset_property_no ON fa.asset (property_no) WHERE property_no IS NOT NULL;
CREATE INDEX ix_asset_class ON fa.asset (class_id, status);
CREATE INDEX ix_asset_custodian ON fa.asset (custodian_id) WHERE custodian_id IS NOT NULL;
CREATE INDEX ix_asset_iar_line ON fa.asset (iar_line_id) WHERE iar_line_id IS NOT NULL;

-- Everything that happened to an asset: the Property Card / Semi-expendable Property Card (TOR 22.9.1(2), (18)).
CREATE TABLE fa.asset_event (
    id               BIGINT IDENTITY NOT NULL CONSTRAINT pk_asset_event PRIMARY KEY,
    asset_id         BIGINT          NOT NULL CONSTRAINT fk_aevent_asset REFERENCES fa.asset (id),
    event_date       DATE            NOT NULL,
    event_type       NVARCHAR(14)    NOT NULL CONSTRAINT ck_aevent_type CHECK (event_type IN
                         ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED')),
    doc_type         NVARCHAR(12)    NULL,
    doc_no           NVARCHAR(60)    NULL,
    custodian_id     BIGINT          NULL,
    org_unit_id      BIGINT          NULL,
    amount           DECIMAL(19,4)   NULL,
    accumulated_after DECIMAL(19,4)  NULL,
    status_after     NVARCHAR(14)    NULL,
    remarks          NVARCHAR(1000)  NULL,
    created_at       DATETIME2(3)    NOT NULL,
    created_by       BIGINT          NULL
);
CREATE INDEX ix_aevent_asset ON fa.asset_event (asset_id, event_date, id);

-- Property Acknowledgement Receipt (PPE) or Inventory Custodian Slip (semi-expendable) (TOR 22.5).
CREATE TABLE fa.accountability (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_accountability PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_acc_public UNIQUE,
    doc_type             NVARCHAR(3)      NOT NULL CONSTRAINT ck_acc_type CHECK (doc_type IN ('PAR', 'ICS')),
    doc_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    employee_id          BIGINT           NOT NULL,       -- ar.employee.id
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_acc_unit REFERENCES org.org_unit (id),
    fund_code            NVARCHAR(30)     NOT NULL,
    issue_date           DATE             NOT NULL,
    remarks              NVARCHAR(1000)   NULL,
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_acc_status CHECK (status IN ('DRAFT', 'ISSUED', 'ACKNOWLEDGED', 'CLOSED', 'VOIDED', 'CANCELLED')),
    received_by_name     NVARCHAR(300)    NULL,           -- the end-user's acceptance (TOR 22.5.1)
    received_at          DATE             NULL,
    journal_id           UNIQUEIDENTIFIER NULL,           -- ICS: semi-expendables charged to expense
    void_journal_id      UNIQUEIDENTIFIER NULL,
    void_reason          NVARCHAR(1000)   NULL,
    source_transfer_id   BIGINT           NULL,           -- issued by a property transfer
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_acc_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    issued_at            DATETIME2(3)     NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_acc_no ON fa.accountability (doc_type, doc_no) WHERE doc_no IS NOT NULL;
CREATE INDEX ix_acc_employee ON fa.accountability (employee_id, status);

CREATE TABLE fa.accountability_line (
    id                BIGINT IDENTITY NOT NULL CONSTRAINT pk_acc_line PRIMARY KEY,
    accountability_id BIGINT          NOT NULL CONSTRAINT fk_accl_acc REFERENCES fa.accountability (id),
    asset_id          BIGINT          NOT NULL CONSTRAINT fk_accl_asset REFERENCES fa.asset (id),
    released_on       DATE            NULL,               -- returned, transferred or disposed
    released_by_doc   NVARCHAR(60)    NULL,
    expensed_here     BIT             NOT NULL,           -- ICS: this slip charged the item to expense
    CONSTRAINT uq_accl UNIQUE (accountability_id, asset_id)
);

-- Property Transfer Report / Inventory Transfer Report, and returns to storage (RRP/RRSP) (TOR 22.7, 22.9.1(7), (12), (21), (22)).
CREATE TABLE fa.property_transfer (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ptransfer PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ptr_public UNIQUE,
    transfer_type        NVARCHAR(8)      NOT NULL CONSTRAINT ck_ptr_type CHECK (transfer_type IN ('TRANSFER', 'RETURN')),
    doc_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    from_employee_id     BIGINT           NOT NULL,
    to_employee_id       BIGINT           NULL,
    to_org_unit_id       BIGINT           NULL CONSTRAINT fk_ptr_unit REFERENCES org.org_unit (id),
    transfer_date        DATE             NOT NULL,
    reason               NVARCHAR(1000)   NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_ptr_status CHECK (status IN ('DRAFT', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    new_accountability_id BIGINT          NULL,
    journal_id           UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_ptr_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_ptr_to CHECK ((transfer_type = 'TRANSFER' AND to_employee_id IS NOT NULL) OR (transfer_type = 'RETURN' AND to_employee_id IS NULL)),
    CONSTRAINT ck_ptr_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_ptr_no ON fa.property_transfer (doc_no) WHERE doc_no IS NOT NULL;

CREATE TABLE fa.property_transfer_line (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_ptr_line PRIMARY KEY,
    transfer_id BIGINT          NOT NULL CONSTRAINT fk_ptrl_ptr REFERENCES fa.property_transfer (id),
    asset_id    BIGINT          NOT NULL CONSTRAINT fk_ptrl_asset REFERENCES fa.asset (id),
    condition   NVARCHAR(200)   NULL,
    CONSTRAINT uq_ptrl UNIQUE (transfer_id, asset_id)
);

-- Monthly depreciation (TOR 22.9.2, MP-10.3-02): prepared, approved, then posted; never recomputed afterwards (MP-10.3-09).
CREATE TABLE fa.depreciation_run (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_dep_run PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_deprun_public UNIQUE,
    period_end      DATE             NOT NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_deprun_status CHECK (status IN ('DRAFT', 'PENDING', 'POSTED', 'REJECTED', 'CANCELLED')),
    total_amount    DECIMAL(19,4)    NOT NULL,
    policy_version_id UNIQUEIDENTIFIER NULL,
    journal_id      UNIQUEIDENTIFIER NULL,
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_deprun_preparer REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_deprun_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
-- one live run per month
CREATE UNIQUE INDEX uq_deprun_period ON fa.depreciation_run (period_end) WHERE status IN ('DRAFT', 'PENDING', 'POSTED');

CREATE TABLE fa.depreciation_line (
    id                BIGINT IDENTITY NOT NULL CONSTRAINT pk_dep_line PRIMARY KEY,
    run_id            BIGINT          NOT NULL CONSTRAINT fk_depl_run REFERENCES fa.depreciation_run (id),
    asset_id          BIGINT          NOT NULL CONSTRAINT fk_depl_asset REFERENCES fa.asset (id),
    months            INT             NOT NULL CONSTRAINT ck_depl_months CHECK (months > 0),
    amount            DECIMAL(19,4)   NOT NULL CONSTRAINT ck_depl_amount CHECK (amount >= 0),
    accumulated_after DECIMAL(19,4)   NOT NULL,
    CONSTRAINT uq_depl UNIQUE (run_id, asset_id)
);

-- Disposal by an approved mode (TOR 22.7.1) of unserviceable, lost or surplus property.
CREATE TABLE fa.disposal (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_disposal PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_disp_public UNIQUE,
    doc_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    mode                 NVARCHAR(30)     NOT NULL,
    fund_code            NVARCHAR(30)     NOT NULL,
    disposal_date        DATE             NOT NULL,
    reason               NVARCHAR(1000)   NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_disp_status CHECK (status IN ('DRAFT', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    mode_version_id      UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_disp_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_disp_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_disp_no ON fa.disposal (doc_no) WHERE doc_no IS NOT NULL;

CREATE TABLE fa.disposal_line (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_disp_line PRIMARY KEY,
    disposal_id BIGINT          NOT NULL CONSTRAINT fk_displ_disp REFERENCES fa.disposal (id),
    asset_id    BIGINT          NOT NULL CONSTRAINT fk_displ_asset REFERENCES fa.asset (id),
    proceeds    DECIMAL(19,4)   NOT NULL CONSTRAINT ck_displ_proceeds CHECK (proceeds >= 0),
    cost        DECIMAL(19,4)   NULL,
    accumulated DECIMAL(19,4)   NULL,
    gain_loss   DECIMAL(19,4)   NULL,           -- positive gain, negative loss
    CONSTRAINT uq_displ UNIQUE (disposal_id, asset_id)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('fa:read', 'fixedassets', N'View the property register, accountabilities, depreciation and property reports'),
    ('fa:asset:manage', 'fixedassets', N'Register property, keep its details and status, issue and void PAR/ICS'),
    ('fa:class:approve', 'fixedassets', N'Approve asset classes and their useful lives and residual values'),
    ('fa:register:approve', 'fixedassets', N'Approve property registered without an IAR (opening balances)'),
    ('fa:transfer:create', 'fixedassets', N'Prepare property transfers and returns'),
    ('fa:transfer:approve', 'fixedassets', N'Approve property transfers and returns'),
    ('fa:depreciation:prepare', 'fixedassets', N'Prepare monthly depreciation runs'),
    ('fa:depreciation:approve', 'fixedassets', N'Approve and post depreciation runs'),
    ('fa:dispose:create', 'fixedassets', N'Prepare property disposals'),
    ('fa:dispose:approve', 'fixedassets', N'Approve property disposals');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'PROPERTY_OFFICER', N'Property Officer', N'Keeps the property register, issues PAR/ICS, prepares transfers, depreciation and disposals.', 1, 0),
    (NEWID(), 'PROPERTY_APPROVER', N'Property Approver', N'Approves property registrations, transfers, returns and disposals.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('PROPERTY_OFFICER', 'fa:read'), ('PROPERTY_OFFICER', 'fa:asset:manage'), ('PROPERTY_OFFICER', 'fa:transfer:create'),
    ('PROPERTY_OFFICER', 'fa:depreciation:prepare'), ('PROPERTY_OFFICER', 'fa:dispose:create'), ('PROPERTY_OFFICER', 'org:unit:read'),
    ('PROPERTY_OFFICER', 'inv:read'), ('PROPERTY_OFFICER', 'proc:read'), ('PROPERTY_OFFICER', 'sup:supplier:read'),
    ('PROPERTY_APPROVER', 'fa:read'), ('PROPERTY_APPROVER', 'fa:register:approve'), ('PROPERTY_APPROVER', 'fa:transfer:approve'),
    ('PROPERTY_APPROVER', 'fa:dispose:approve'), ('PROPERTY_APPROVER', 'org:unit:read'),
    ('CHIEF_ACCOUNTANT', 'fa:read'), ('CHIEF_ACCOUNTANT', 'fa:class:approve'), ('CHIEF_ACCOUNTANT', 'fa:depreciation:approve'),
    ('AUDITOR', 'fa:read'), ('ACCOUNTANT', 'fa:read')
) AS m (role_code, p) ON r.code = m.role_code
WHERE EXISTS (SELECT 1 FROM iam.permission x WHERE x.code = m.p);

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('PROPERTY_OFFICER', 'PROPERTY_APPROVER', N'Property Officer and Property Approver cannot be held by the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'FA_CLASS', N'Asset class', N'An asset class with its useful life and residual value', 0),
    (NEWID(), 'FA_REGISTER', N'Property registration', N'Property registered without an IAR, e.g. opening balances', 0),
    (NEWID(), 'FA_TRANSFER', N'Property transfer or return', N'Transfer of property to another employee or office, or its return to storage', 0),
    (NEWID(), 'FA_DEPRECIATION', N'Depreciation run', N'Monthly depreciation of PPE', 0),
    (NEWID(), 'FA_DISPOSAL', N'Property disposal', N'Disposal of property by an approved mode (TOR 22.7.1)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_4',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('FA_CLASS', 'FA_REGISTER', 'FA_TRANSFER', 'FA_DEPRECIATION', 'FA_DISPOSAL');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('FA_CLASS', N'Chief accountant approval', 'fa:class:approve'),
             ('FA_REGISTER', N'Property approval', 'fa:register:approve'),
             ('FA_TRANSFER', N'Property approval', 'fa:transfer:approve'),
             ('FA_DEPRECIATION', N'Chief accountant approval', 'fa:depreciation:approve'),
             ('FA_DISPOSAL', N'Disposal approval', 'fa:dispose:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO/COA settings, not seeded.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fa.depreciation-policy', N'Depreciation: JSON {"start": "SAME_MONTH" | "NEXT_MONTH"} — the first month an acquired PPE is depreciated (straight line over the class''s useful life, to its residual value)',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('fa.disposal-modes', N'Approved modes of disposal: JSON list of {"code", "name", "proceeds": true if the mode can bring proceeds (e.g. sale)}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('fa.capitalization-threshold', N'Unit cost from which an item is PPE rather than semi-expendable (pesos); when set, registration checks the class kind against it',
     'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL);
