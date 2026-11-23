-- Inventory movements beyond receipt and issue (TOR 22.4.8, 23.20, 23.22(1)): transfers between warehouses,
-- adjustments, physical counts that produce adjustments, and purchase returns to the supplier; and purchase
-- discounts on supplier invoices. Number formats, approvers and accounts are PCSO's, not seeded.

-- Transfers, adjustments and purchase returns share one document table; the type decides which columns apply.
CREATE TABLE inv.stock_document (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_stock_document PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_sdoc_public UNIQUE,
    doc_type             NVARCHAR(12)     NOT NULL CONSTRAINT ck_sdoc_type CHECK (doc_type IN ('TRANSFER', 'ADJUSTMENT', 'RETURN')),
    doc_no               NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_sdoc_fund REFERENCES org.fund (code),
    warehouse_id         BIGINT           NOT NULL CONSTRAINT fk_sdoc_wh REFERENCES inv.warehouse (id),   -- from (transfer), at (adjustment, return)
    to_warehouse_id      BIGINT           NULL CONSTRAINT fk_sdoc_to_wh REFERENCES inv.warehouse (id),    -- transfer only
    doc_date             DATE             NOT NULL,
    reason               NVARCHAR(1000)   NOT NULL,
    iar_id               UNIQUEIDENTIFIER NULL,                                                         -- return: the IAR returned against
    iar_no               NVARCHAR(60)     NULL,
    po_id                UNIQUEIDENTIFIER NULL,
    po_no                NVARCHAR(60)     NULL,
    supplier_id          BIGINT           NULL,
    count_id             BIGINT           NULL,                                                         -- adjustment from a physical count
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_sdoc_status CHECK (status IN ('DRAFT', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_sdoc_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_sdoc_transfer CHECK ((doc_type = 'TRANSFER' AND to_warehouse_id IS NOT NULL AND to_warehouse_id <> warehouse_id)
                                       OR (doc_type <> 'TRANSFER' AND to_warehouse_id IS NULL)),
    CONSTRAINT ck_sdoc_return CHECK (doc_type <> 'RETURN' OR (iar_id IS NOT NULL AND po_id IS NOT NULL)),
    CONSTRAINT ck_sdoc_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_sdoc_no ON inv.stock_document (doc_type, doc_no) WHERE doc_no IS NOT NULL;
CREATE INDEX ix_sdoc_status ON inv.stock_document (doc_type, status);
CREATE INDEX ix_sdoc_iar ON inv.stock_document (iar_id) WHERE iar_id IS NOT NULL;

CREATE TABLE inv.stock_document_line (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_sdoc_line PRIMARY KEY,
    document_id  BIGINT          NOT NULL CONSTRAINT fk_sdocl_doc REFERENCES inv.stock_document (id),
    line_no      INT             NOT NULL,
    item_id      BIGINT          NULL CONSTRAINT fk_sdocl_item REFERENCES inv.item (id),   -- null: a non-stock line returned
    iar_line_id  BIGINT          NULL CONSTRAINT fk_sdocl_iar_line REFERENCES inv.iar_line (id),
    description  NVARCHAR(1000)  NOT NULL,
    quantity     DECIMAL(19,4)   NOT NULL,      -- adjustments: positive = found/added, negative = lost/removed
    unit_cost    DECIMAL(19,4)   NULL,          -- adjustments that add stock: the cost they are valued at
    amount       DECIMAL(19,4)   NULL,          -- value moved, once applied (returns: the receipt value at the PO price)
    cost_out     DECIMAL(19,4)   NULL,          -- returns of stock: the cost taken out of inventory
    CONSTRAINT uq_sdocl UNIQUE (document_id, line_no),
    CONSTRAINT ck_sdocl_qty CHECK (quantity <> 0)
);
CREATE INDEX ix_sdocl_iar_line ON inv.stock_document_line (iar_line_id) WHERE iar_line_id IS NOT NULL;

-- Physical count of a warehouse for a fund (TOR 23.20, 23.22(1)): the system quantity when the count opened, and
-- what was counted. Approval turns the differences into an adjustment.
CREATE TABLE inv.physical_count (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_physical_count PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcount_public UNIQUE,
    count_no             NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    warehouse_id         BIGINT           NOT NULL CONSTRAINT fk_pcount_wh REFERENCES inv.warehouse (id),
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_pcount_fund REFERENCES org.fund (code),
    count_date           DATE             NOT NULL,
    opened_at            DATETIME2(3)     NOT NULL,
    remarks              NVARCHAR(1000)   NULL,
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_pcount_status CHECK (status IN ('OPEN', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    adjustment_id        BIGINT           NULL CONSTRAINT fk_pcount_adj REFERENCES inv.stock_document (id),
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_pcount_preparer REFERENCES iam.fas_user (id),
    submitted_at         DATETIME2(3)     NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_pcount_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_pcount_no ON inv.physical_count (count_no) WHERE count_no IS NOT NULL;
-- one open count per warehouse and fund at a time
CREATE UNIQUE INDEX uq_pcount_open ON inv.physical_count (warehouse_id, fund_code) WHERE status IN ('OPEN', 'PENDING');

CREATE TABLE inv.physical_count_line (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_pcount_line PRIMARY KEY,
    count_id    BIGINT          NOT NULL CONSTRAINT fk_pcl_count REFERENCES inv.physical_count (id),
    item_id     BIGINT          NOT NULL CONSTRAINT fk_pcl_item REFERENCES inv.item (id),
    system_qty  DECIMAL(19,4)   NOT NULL,
    system_cost DECIMAL(19,4)   NOT NULL,
    counted_qty DECIMAL(19,4)   NULL CONSTRAINT ck_pcl_counted CHECK (counted_qty >= 0),
    unit_cost   DECIMAL(19,4)   NULL,           -- for an item found that the system shows none of
    remarks     NVARCHAR(500)   NULL,
    CONSTRAINT uq_pcl UNIQUE (count_id, item_id)
);
GO

-- the stock card now shows transfers, adjustments and returns
ALTER TABLE inv.stock_movement DROP CONSTRAINT ck_mov_type;
ALTER TABLE inv.stock_movement ADD CONSTRAINT ck_mov_type CHECK (movement_type IN ('RECEIPT', 'ISSUE', 'TRANSFER', 'ADJUST', 'RETURN'));

-- purchase discounts stated on a supplier invoice line (TOR 22.4.8): the line pays its amount less the discount
ALTER TABLE ap.supplier_invoice_line ADD discount DECIMAL(19,4) NOT NULL CONSTRAINT df_sinvl_discount DEFAULT 0;
GO
ALTER TABLE ap.supplier_invoice_line ADD CONSTRAINT ck_sinvl_discount CHECK (discount >= 0);   -- above the amount: a match exception

INSERT INTO iam.permission (code, module, description) VALUES
    ('inv:transfer:create', 'inventory', N'Prepare transfers of stock between warehouses'),
    ('inv:transfer:approve', 'inventory', N'Approve transfers of stock between warehouses'),
    ('inv:adjust:create', 'inventory', N'Prepare stock adjustments and run physical counts'),
    ('inv:adjust:approve', 'inventory', N'Approve stock adjustments and physical count results'),
    ('inv:return:create', 'inventory', N'Prepare purchase returns to suppliers'),
    ('inv:return:approve', 'inventory', N'Approve purchase returns to suppliers');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('SUPPLY_OFFICER', 'inv:transfer:create'), ('SUPPLY_OFFICER', 'inv:adjust:create'), ('SUPPLY_OFFICER', 'inv:return:create'),
    ('INVENTORY_APPROVER', 'inv:transfer:approve'), ('INVENTORY_APPROVER', 'inv:return:approve'),
    ('CHIEF_ACCOUNTANT', 'inv:adjust:approve')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'INV_TRANSFER', N'Stock transfer', N'Transfer of stock between warehouses', 0),
    (NEWID(), 'INV_ADJUSTMENT', N'Stock adjustment', N'Adjustment of stock for losses, damage, findings or corrections', 0),
    (NEWID(), 'INV_COUNT', N'Physical count', N'Results of a physical count, posted as an adjustment (TOR 23.20)', 0),
    (NEWID(), 'INV_RETURN', N'Purchase return', N'Return of accepted goods to the supplier (TOR 22.4.8)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_3',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('INV_TRANSFER', 'INV_ADJUSTMENT', 'INV_COUNT', 'INV_RETURN');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('INV_TRANSFER', N'Transfer approval', 'inv:transfer:approve'),
             ('INV_ADJUSTMENT', N'Adjustment approval', 'inv:adjust:approve'),
             ('INV_COUNT', N'Count approval', 'inv:adjust:approve'),
             ('INV_RETURN', N'Return approval', 'inv:return:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
