-- Phase 4: inventory and receiving (TOR 23, 22.4.1, 22.4.2, 22.4.10). Stock is kept per item, warehouse and fund, in
-- cost layers, valued by the costing method approved for the item's category (FIFO or moving weighted average,
-- TOR 23.13, 23.14; CL-037). Accounts come from posting rules; number formats and approval levels are PCSO's.

CREATE SCHEMA inv;
GO

CREATE TABLE inv.item_category (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_item_category PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_icat_public UNIQUE,
    code            NVARCHAR(30)     NOT NULL CONSTRAINT uq_icat_code UNIQUE,   -- also the subtype of the INVENTORY posting rules
    name            NVARCHAR(200)    NOT NULL,
    costing_method  NVARCHAR(16)     NOT NULL CONSTRAINT ck_icat_method CHECK (costing_method IN ('FIFO', 'WEIGHTED_AVERAGE')),
    pending_method  NVARCHAR(16)     NULL CONSTRAINT ck_icat_pending CHECK (pending_method IN ('FIFO', 'WEIGHTED_AVERAGE')),
    pending_reason  NVARCHAR(1000)   NULL,
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL
);

-- Centralized item master (TOR 23.3, 23.8): item codes of at least 20 characters' capacity, as PCSO prescribes.
CREATE TABLE inv.item (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_item PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_item_public UNIQUE,
    item_code     NVARCHAR(50)     NOT NULL CONSTRAINT uq_item_code UNIQUE,
    name          NVARCHAR(300)    NOT NULL,
    description   NVARCHAR(1000)   NULL,
    category_id   BIGINT           NOT NULL CONSTRAINT fk_item_cat REFERENCES inv.item_category (id),
    unit          NVARCHAR(30)     NOT NULL,
    reorder_point DECIMAL(19,4)    NULL,
    critical_level DECIMAL(19,4)   NULL,
    active        BIT              NOT NULL,
    created_at    DATETIME2(3)     NOT NULL,
    updated_at    DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL
);

-- Warehouses and their hierarchy (TOR 23.16, 23.24, 23.25).
CREATE TABLE inv.warehouse (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_warehouse PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wh_public UNIQUE,
    code         NVARCHAR(30)     NOT NULL CONSTRAINT uq_wh_code UNIQUE,
    name         NVARCHAR(200)    NOT NULL,
    org_unit_id  BIGINT           NOT NULL CONSTRAINT fk_wh_unit REFERENCES org.org_unit (id),
    parent_id    BIGINT           NULL CONSTRAINT fk_wh_parent REFERENCES inv.warehouse (id),
    active       BIT              NOT NULL,
    created_at   DATETIME2(3)     NOT NULL,
    row_version  BIGINT           NOT NULL
);
GO

-- Inspection and Acceptance Reports against purchase orders (TOR 22.4.1, 22.4.2, 23.10).
CREATE TABLE inv.iar (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_iar PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_iar_public UNIQUE,
    iar_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    po_id                UNIQUEIDENTIFIER NOT NULL,      -- procurement purchase order (public ID)
    po_no                NVARCHAR(60)     NOT NULL,
    supplier_id          BIGINT           NOT NULL CONSTRAINT fk_iar_supplier REFERENCES sup.supplier (id),
    fund_code            NVARCHAR(30)     NOT NULL,
    warehouse_id         BIGINT           NOT NULL CONSTRAINT fk_iar_wh REFERENCES inv.warehouse (id),
    delivery_date        DATE             NOT NULL,
    dr_no                NVARCHAR(60)     NOT NULL,      -- supplier's delivery receipt
    si_no                NVARCHAR(60)     NULL,          -- supplier's sales invoice
    inspection_remarks   NVARCHAR(1000)   NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_iar_status CHECK (status IN ('DRAFT', 'PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_iar_no ON inv.iar (iar_no) WHERE iar_no IS NOT NULL;
-- One IAR per delivery receipt of a PO: the same delivery cannot be received twice (TOR 22.4.1).
CREATE UNIQUE INDEX uq_iar_delivery ON inv.iar (po_id, dr_no) WHERE status <> 'CANCELLED' AND status <> 'REJECTED';

CREATE TABLE inv.iar_line (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_iar_line PRIMARY KEY,
    iar_id        BIGINT           NOT NULL CONSTRAINT fk_iarl_iar REFERENCES inv.iar (id),
    line_no       INT              NOT NULL,
    po_line_id    BIGINT           NOT NULL,
    item_id       BIGINT           NULL CONSTRAINT fk_iarl_item REFERENCES inv.item (id),   -- null for non-stock lines (services, etc.)
    description   NVARCHAR(1000)   NOT NULL,
    unit          NVARCHAR(30)     NOT NULL,
    qty_delivered DECIMAL(19,4)    NOT NULL CONSTRAINT ck_iarl_del CHECK (qty_delivered > 0),
    qty_accepted  DECIMAL(19,4)    NOT NULL,
    unit_cost     DECIMAL(19,4)    NOT NULL,
    amount        DECIMAL(19,4)    NOT NULL,
    batch_no      NVARCHAR(60)     NULL,
    expiry_date   DATE             NULL,
    CONSTRAINT ck_iarl_acc CHECK (qty_accepted >= 0 AND qty_accepted <= qty_delivered)
);
GO

-- Cost layers (lots) and balances per item, warehouse and fund (TOR 23.13, 23.19).
CREATE TABLE inv.stock_lot (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_stock_lot PRIMARY KEY,
    item_id       BIGINT           NOT NULL CONSTRAINT fk_lot_item REFERENCES inv.item (id),
    warehouse_id  BIGINT           NOT NULL CONSTRAINT fk_lot_wh REFERENCES inv.warehouse (id),
    fund_code     NVARCHAR(30)     NOT NULL,
    received_on   DATE             NOT NULL,
    qty_received  DECIMAL(19,4)    NOT NULL,
    qty_remaining DECIMAL(19,4)    NOT NULL,
    unit_cost     DECIMAL(19,4)    NOT NULL,
    cost_remaining DECIMAL(19,4)   NOT NULL,      -- value left in the layer (exact, so FIFO issues leave no rounding residue)
    batch_no      NVARCHAR(60)     NULL,
    expiry_date   DATE             NULL,
    supplier_id   BIGINT           NULL,
    dr_no         NVARCHAR(60)     NULL,
    si_no         NVARCHAR(60)     NULL,
    source_ref    NVARCHAR(60)     NOT NULL,      -- IAR number
    row_version   BIGINT           NOT NULL,
    CONSTRAINT ck_lot_qty CHECK (qty_remaining >= 0 AND qty_remaining <= qty_received)
);
CREATE INDEX ix_lot_open ON inv.stock_lot (item_id, warehouse_id, fund_code, received_on) WHERE qty_remaining > 0;

CREATE TABLE inv.stock_balance (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_stock_balance PRIMARY KEY,
    item_id      BIGINT           NOT NULL CONSTRAINT fk_bal_item REFERENCES inv.item (id),
    warehouse_id BIGINT           NOT NULL CONSTRAINT fk_bal_wh REFERENCES inv.warehouse (id),
    fund_code    NVARCHAR(30)     NOT NULL,
    quantity     DECIMAL(19,4)    NOT NULL,
    total_cost   DECIMAL(19,4)    NOT NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT uq_balance UNIQUE (item_id, warehouse_id, fund_code),
    CONSTRAINT ck_bal_qty CHECK (quantity >= 0 AND total_cost >= 0)
);

-- Every receipt and issue, with the balance after it: the stock card (TOR 23.19, 23.22(2), 23.22(7)).
CREATE TABLE inv.stock_movement (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_stock_movement PRIMARY KEY,
    item_id        BIGINT           NOT NULL CONSTRAINT fk_mov_item REFERENCES inv.item (id),
    warehouse_id   BIGINT           NOT NULL CONSTRAINT fk_mov_wh REFERENCES inv.warehouse (id),
    fund_code      NVARCHAR(30)     NOT NULL,
    movement_date  DATE             NOT NULL,
    movement_type  NVARCHAR(10)     NOT NULL CONSTRAINT ck_mov_type CHECK (movement_type IN ('RECEIPT', 'ISSUE')),
    quantity       DECIMAL(19,4)    NOT NULL,      -- positive in, negative out
    unit_cost      DECIMAL(19,4)    NOT NULL,
    total_cost     DECIMAL(19,4)    NOT NULL,      -- positive in, negative out
    balance_qty    DECIMAL(19,4)    NOT NULL,
    balance_cost   DECIMAL(19,4)    NOT NULL,
    doc_type       NVARCHAR(10)     NOT NULL,      -- IAR or RIS
    doc_no         NVARCHAR(60)     NOT NULL,
    org_unit_id    BIGINT           NULL,          -- requesting office of an issue
    pr_no          NVARCHAR(60)     NULL,
    po_no          NVARCHAR(60)     NULL,
    supplier_id    BIGINT           NULL,
    dr_no          NVARCHAR(60)     NULL,
    si_no          NVARCHAR(60)     NULL,
    batch_no       NVARCHAR(60)     NULL,
    expiry_date    DATE             NULL,
    created_at     DATETIME2(3)     NOT NULL
);
CREATE INDEX ix_mov_card ON inv.stock_movement (item_id, warehouse_id, fund_code, movement_date, id);
GO

-- Requisition and Issue Slips (TOR 23.7, 23.9, 23.22(3)).
CREATE TABLE inv.ris (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ris PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ris_public UNIQUE,
    ris_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_ris_unit REFERENCES org.org_unit (id),    -- requesting office
    warehouse_id         BIGINT           NOT NULL CONSTRAINT fk_ris_wh REFERENCES inv.warehouse (id),
    fund_code            NVARCHAR(30)     NOT NULL,
    purpose              NVARCHAR(1000)   NOT NULL,
    ris_date             DATE             NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_ris_status CHECK (status IN ('DRAFT', 'PENDING', 'APPROVED', 'ISSUED', 'REJECTED', 'CANCELLED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    requested_by         BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    approved_by          BIGINT           NULL,
    approved_at          DATETIME2(3)     NULL,
    issued_by            BIGINT           NULL,
    issued_at            DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_ris_no ON inv.ris (ris_no) WHERE ris_no IS NOT NULL;

CREATE TABLE inv.ris_line (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_ris_line PRIMARY KEY,
    ris_id        BIGINT          NOT NULL CONSTRAINT fk_risl_ris REFERENCES inv.ris (id),
    line_no       INT             NOT NULL,
    item_id       BIGINT          NOT NULL CONSTRAINT fk_risl_item REFERENCES inv.item (id),
    qty_requested DECIMAL(19,4)   NOT NULL CONSTRAINT ck_risl_req CHECK (qty_requested > 0),
    qty_issued    DECIMAL(19,4)   NOT NULL,
    unit_cost     DECIMAL(19,4)   NULL,
    total_cost    DECIMAL(19,4)   NULL,
    CONSTRAINT ck_risl_iss CHECK (qty_issued >= 0 AND qty_issued <= qty_requested)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('inv:read', 'inventory', N'View items, warehouses, stock, IARs and RISs'),
    ('inv:item:manage', 'inventory', N'Keep the item master, categories and warehouses'),
    ('inv:costing:approve', 'inventory', N'Approve a change of a category''s costing method'),
    ('inv:iar:create', 'inventory', N'Record deliveries and prepare Inspection and Acceptance Reports'),
    ('inv:iar:accept', 'inventory', N'Inspect and accept deliveries (approve IARs)'),
    ('inv:ris:create', 'inventory', N'Prepare Requisition and Issue Slips for an office'),
    ('inv:ris:approve', 'inventory', N'Approve Requisition and Issue Slips'),
    ('inv:issue', 'inventory', N'Issue stock against approved Requisition and Issue Slips');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'SUPPLY_OFFICER', N'Supply / Property Officer', N'Keeps items and warehouses, receives deliveries, issues stock.', 1, 0),
    (NEWID(), 'INSPECTION_OFFICER', N'Inspection and Acceptance Officer', N'Inspects and accepts deliveries.', 1, 0),
    (NEWID(), 'INVENTORY_APPROVER', N'Inventory Approver', N'Approves Requisition and Issue Slips.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('SUPPLY_OFFICER', 'inv:read'), ('SUPPLY_OFFICER', 'inv:item:manage'), ('SUPPLY_OFFICER', 'inv:iar:create'), ('SUPPLY_OFFICER', 'inv:issue'),
    ('SUPPLY_OFFICER', 'proc:read'), ('SUPPLY_OFFICER', 'sup:supplier:read'),
    ('INSPECTION_OFFICER', 'inv:read'), ('INSPECTION_OFFICER', 'inv:iar:accept'), ('INSPECTION_OFFICER', 'proc:read'),
    ('INVENTORY_APPROVER', 'inv:read'), ('INVENTORY_APPROVER', 'inv:ris:approve'),
    ('REQUISITIONER', 'inv:read'), ('REQUISITIONER', 'inv:ris:create'),
    ('CHIEF_ACCOUNTANT', 'inv:read'), ('CHIEF_ACCOUNTANT', 'inv:costing:approve'),
    ('PROCUREMENT_OFFICER', 'inv:read'), ('PROCUREMENT_APPROVER', 'inv:read'), ('AUDITOR', 'inv:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('SUPPLY_OFFICER', 'INSPECTION_OFFICER', N'Supply Officer and Inspection Officer cannot be held by the same person'),
             ('SUPPLY_OFFICER', 'INVENTORY_APPROVER', N'Supply Officer and Inventory Approver cannot be held by the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'INV_IAR', N'Inspection and acceptance', N'Inspection and acceptance of a delivery (TOR 22.4.1); levels as PCSO defines', 0),
    (NEWID(), 'INV_RIS', N'Requisition and issue slip', N'Approval of a requisition; up to five levels by item, amount and class (TOR 23.4, CL-016)', 0),
    (NEWID(), 'INV_COSTING', N'Costing method change', N'Change of a category''s costing method (TOR 23.14)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('INV_IAR', 'INV_RIS', 'INV_COSTING');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('INV_IAR', N'Inspection and acceptance', 'inv:iar:accept'),
             ('INV_RIS', N'RIS approval', 'inv:ris:approve'),
             ('INV_COSTING', N'Chief accountant approval', 'inv:costing:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- Roles whose screens pick an office (cash, budget, petty cash, AR, procurement, inventory) need to read the org
-- structure; found when a requisitioner could not choose an office for a requisition.
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'org:unit:read' FROM iam.role r
WHERE r.code IN ('COLLECTING_OFFICER', 'TREASURY_OFFICER', 'TREASURER', 'BUDGET_OFFICER', 'BUDGET_APPROVER', 'AR_ACCOUNTANT', 'REQUISITIONER',
                 'PROCUREMENT_OFFICER', 'SUPPLY_OFFICER', 'INVENTORY_APPROVER')
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission p WHERE p.role_id = r.id AND p.permission_code = 'org:unit:read');
