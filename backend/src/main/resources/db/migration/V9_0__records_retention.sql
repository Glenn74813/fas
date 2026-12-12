-- Increment 69: records retention (TOR 1.13: detailed financial records kept at least ten years under the government's
-- retention policies; RA 9470, National Archives of the Philippines General Records Disposition Schedule, NAP General
-- Circular No. 5, s. 2023; COA). Every kind of record is on the schedule (each module lists its own); each records
-- series has an effective-dated, approved retention rule (years or permanent, the GRDS item, the legal basis, when the
-- period starts); records past their active period are copied to the archive with a SHA-256 checksum per record and
-- per batch; a disposal request names NAP's authority, is approved by another person, and leaves a tombstone of every
-- record disposed of (number, date, amount, checksum, authority), never a silent loss. Source documents refuse deletes
-- in the database, as journals and the audit trail already do; only never-numbered drafts may be deleted.

-- 1. The retention schedule: one approved version per records series in force on a day (as cfg.config_version).
CREATE TABLE ops.retention_series (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_retention_series PRIMARY KEY,
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_retention_series_public UNIQUE,
    record_family       NVARCHAR(40)     NOT NULL,
    series_title        NVARCHAR(300)    NOT NULL,      -- the records series as the GRDS names it
    grds_item           NVARCHAR(100)    NOT NULL,      -- the NAP GRDS item reference
    retention_years     INT              NULL,          -- null when permanent
    permanent           BIT              NOT NULL,
    active_years        INT              NOT NULL,      -- years in the active database before the archive copy is made
    post_audit_required BIT              NOT NULL,      -- disposed of only when the year is post-audited by COA
    legal_basis         NVARCHAR(500)    NOT NULL,
    retention_trigger   NVARCHAR(300)    NOT NULL,      -- when the period starts, e.g. after post-audit and final settlement
    effective_from      DATE             NOT NULL,
    effective_to        DATE             NULL,
    status              NVARCHAR(20)     NOT NULL CONSTRAINT ck_rs_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    proposed_by         BIGINT           NOT NULL CONSTRAINT fk_rs_proposer REFERENCES iam.fas_user (id),
    proposed_at         DATETIME2(3)     NOT NULL,
    proposal_reason     NVARCHAR(1000)   NOT NULL,
    decided_by          BIGINT           NULL CONSTRAINT fk_rs_decider REFERENCES iam.fas_user (id),
    decided_at          DATETIME2(3)     NULL,
    decision_reason     NVARCHAR(1000)   NULL,
    row_version         BIGINT           NOT NULL,
    -- TOR 1.13: at least ten years, unless kept permanently
    CONSTRAINT ck_rs_years CHECK ((permanent = 1 AND retention_years IS NULL) OR (permanent = 0 AND retention_years BETWEEN 10 AND 100)),
    CONSTRAINT ck_rs_active CHECK (active_years BETWEEN 0 AND 100 AND (permanent = 1 OR active_years <= retention_years)),
    CONSTRAINT ck_rs_period CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_rs_decided CHECK ((decided_by IS NULL AND decided_at IS NULL) OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
    CONSTRAINT ck_rs_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
CREATE UNIQUE INDEX uq_rs_approved_start ON ops.retention_series (record_family, effective_from) WHERE status = 'APPROVED';
CREATE INDEX ix_rs_lookup ON ops.retention_series (record_family, status, effective_from);

-- 2. The years COA has post-audited (its Annual Audit Report received): financial records of a year not yet
-- post-audited are never disposed of (GRDS: "provided post-audited and finally settled").
CREATE TABLE ops.post_audited_year (
    year_no       INT            NOT NULL CONSTRAINT pk_post_audited_year PRIMARY KEY,
    aar_reference NVARCHAR(200)  NOT NULL,      -- e.g. the COA Annual Audit Report on PCSO for the year
    aar_date      DATE           NOT NULL,
    remarks       NVARCHAR(1000) NULL,
    recorded_by   BIGINT         NOT NULL CONSTRAINT fk_pay_recorder REFERENCES iam.fas_user (id),
    recorded_at   DATETIME2(3)   NOT NULL,
    CONSTRAINT ck_pay_year CHECK (year_no BETWEEN 1900 AND 2200)
);

-- 3. The archive: a copy of each record past its active period (with its lines, as JSON) and its SHA-256 checksum,
-- made in batches whose checksum covers every record's. A record is in the archive once (restored records may be
-- archived again later); a disposed record keeps its checksum, its content is cleared.
CREATE TABLE ops.archive_batch (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_archive_batch PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_archive_batch_public UNIQUE,
    batch_no      NVARCHAR(30)     NOT NULL CONSTRAINT uq_archive_batch_no UNIQUE,
    record_family NVARCHAR(40)     NOT NULL,
    cutoff_date   DATE             NOT NULL,      -- records whose clock started on or before it
    records       INT              NOT NULL,
    batch_sha256  CHAR(64)         NOT NULL,      -- SHA-256 of the records' checksums in order
    created_by    BIGINT           NOT NULL CONSTRAINT fk_ab_creator REFERENCES iam.fas_user (id),
    created_at    DATETIME2(3)     NOT NULL
);

CREATE TABLE ops.archive_record (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_archive_record PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_archive_record_public UNIQUE,
    batch_id       BIGINT           NOT NULL CONSTRAINT fk_ar_batch REFERENCES ops.archive_batch (id),
    record_family  NVARCHAR(40)     NOT NULL,
    record_ref     NVARCHAR(100)    NOT NULL,
    record_no      NVARCHAR(300)    NULL,
    record_date    DATE             NULL,
    clock_date     DATE             NOT NULL,
    amount         DECIMAL(19, 4)   NULL,
    party          NVARCHAR(400)    NULL,
    content        NVARCHAR(MAX)    NULL,         -- cleared only when the record is disposed of
    content_sha256 CHAR(64)         NOT NULL,
    status         NVARCHAR(10)     NOT NULL CONSTRAINT ck_arc_status CHECK (status IN ('ARCHIVED', 'RESTORED', 'DISPOSED')),
    archived_at    DATETIME2(3)     NOT NULL,
    restored_by    BIGINT           NULL CONSTRAINT fk_arc_restorer REFERENCES iam.fas_user (id),
    restored_at    DATETIME2(3)     NULL,
    restore_reason NVARCHAR(1000)   NULL,
    disposed_at    DATETIME2(3)     NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_arc_content CHECK ((status = 'DISPOSED' AND content IS NULL AND disposed_at IS NOT NULL) OR (status <> 'DISPOSED' AND content IS NOT NULL)),
    CONSTRAINT ck_arc_restored CHECK (status <> 'RESTORED' OR (restored_by IS NOT NULL AND restored_at IS NOT NULL AND restore_reason IS NOT NULL))
);
CREATE UNIQUE INDEX uq_arc_record ON ops.archive_record (record_family, record_ref) WHERE status IN ('ARCHIVED', 'DISPOSED');
CREATE INDEX ix_arc_family_date ON ops.archive_record (record_family, record_date);
CREATE INDEX ix_arc_number ON ops.archive_record (record_no);
CREATE INDEX ix_arc_batch ON ops.archive_record (batch_id);

-- 4. Disposal: a request under NAP's authority, approved by someone else; its items are the tombstones.
CREATE TABLE ops.disposal_request (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_disposal_request PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_disposal_request_public UNIQUE,
    request_no         NVARCHAR(30)     NOT NULL CONSTRAINT uq_disposal_request_no UNIQUE,
    record_family      NVARCHAR(40)     NOT NULL,
    nap_authority_no   NVARCHAR(100)    NOT NULL,   -- NAP's authority to dispose of the records
    nap_authority_date DATE             NOT NULL,
    disposal_method    NVARCHAR(12)     NOT NULL CONSTRAINT ck_dr_method CHECK (disposal_method IN ('SHREDDING', 'PULPING', 'ERASURE')),
    records            INT              NOT NULL,
    total_amount       DECIMAL(19, 4)   NULL,
    status             NVARCHAR(20)     NOT NULL CONSTRAINT ck_dr_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    reason             NVARCHAR(1000)   NOT NULL,
    requested_by       BIGINT           NOT NULL CONSTRAINT fk_dr_requester REFERENCES iam.fas_user (id),
    requested_at       DATETIME2(3)     NOT NULL,
    decided_by         BIGINT           NULL CONSTRAINT fk_dr_decider REFERENCES iam.fas_user (id),
    decided_at         DATETIME2(3)     NULL,
    decision_reason    NVARCHAR(1000)   NULL,
    coa_notified_at    DATETIME2(3)     NULL,       -- the COA auditor told of the approved disposal (in-app notice)
    row_version        BIGINT           NOT NULL,
    CONSTRAINT ck_dr_records CHECK (records > 0),
    CONSTRAINT ck_dr_decided CHECK ((decided_by IS NULL AND decided_at IS NULL) OR (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
    CONSTRAINT ck_dr_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE INDEX ix_dr_status ON ops.disposal_request (status, requested_at);

CREATE TABLE ops.disposal_item (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_disposal_item PRIMARY KEY,
    request_id        BIGINT           NOT NULL CONSTRAINT fk_di_request REFERENCES ops.disposal_request (id),
    archive_record_id BIGINT           NOT NULL CONSTRAINT fk_di_archive REFERENCES ops.archive_record (id),
    record_family     NVARCHAR(40)     NOT NULL,
    record_ref        NVARCHAR(100)    NOT NULL,
    record_no         NVARCHAR(300)    NULL,
    record_date       DATE             NULL,
    amount            DECIMAL(19, 4)   NULL,
    party             NVARCHAR(400)    NULL,
    content_sha256    CHAR(64)         NOT NULL,
    disposed_at       DATETIME2(3)     NULL,        -- set when the request is approved
    CONSTRAINT uq_di_record UNIQUE (request_id, archive_record_id)
);
CREATE INDEX ix_di_archive ON ops.disposal_item (archive_record_id);
GO

-- The archive and the tombstones are never deleted; a checksum never changes; content is cleared only on disposal.
CREATE TRIGGER ops.trg_archive_batch_kept ON ops.archive_batch AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52150, 'Archive batches are kept and cannot be changed (TOR 1.13)', 1;
END;
GO

CREATE TRIGGER ops.trg_archive_record_kept ON ops.archive_record AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted) AND NOT EXISTS (SELECT 1 FROM inserted)
        THROW 52151, 'Archived records are kept and cannot be deleted (TOR 1.13); dispose of them through an approved disposal request', 1;
    IF EXISTS (SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
               WHERE i.content_sha256 <> d.content_sha256 OR i.record_ref <> d.record_ref OR i.record_family <> d.record_family OR i.batch_id <> d.batch_id
                  OR d.status = 'DISPOSED'
                  OR (i.content IS NULL AND i.status <> 'DISPOSED')
                  OR (i.content IS NOT NULL AND d.content IS NOT NULL AND i.content <> d.content))
        THROW 52152, 'An archived record and its checksum cannot be changed; a disposed record stays disposed', 1;
END;
GO

CREATE TRIGGER ops.trg_disposal_item_kept ON ops.disposal_item AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted) AND NOT EXISTS (SELECT 1 FROM inserted)
        THROW 52153, 'Disposal records are kept as the tombstone of what was disposed of (TOR 1.13)', 1;
    IF EXISTS (SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
               WHERE d.disposed_at IS NOT NULL OR i.content_sha256 <> d.content_sha256 OR i.record_ref <> d.record_ref OR i.archive_record_id <> d.archive_record_id)
        THROW 52154, 'A disposal record cannot be changed', 1;
END;
GO

CREATE TRIGGER ops.trg_retention_kept ON ops.disposal_request AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52155, 'Disposal requests are kept (TOR 1.13)', 1;
END;
GO

CREATE TRIGGER ops.trg_retention_series_kept ON ops.retention_series AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    THROW 52156, 'Retention schedule versions are kept; withdraw or supersede them instead', 1;
END;
GO

-- 5. Source documents refuse deletes (TOR 1.13), as journals and the audit trail do; only never-numbered drafts may go.
CREATE TRIGGER acct.trg_journal_kept ON acct.journal AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND journal_no IS NULL))
        THROW 52101, 'Journals are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER acct.trg_fiscal_year_kept ON acct.fiscal_year AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52102, 'Fiscal years (the books of accounts) are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ap.trg_dv_kept ON ap.disbursement_voucher AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND dv_no IS NULL))
        THROW 52103, 'Disbursement vouchers are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ap.trg_payment_request_kept ON ap.payment_request AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND rfp_no IS NULL))
        THROW 52104, 'Requests for payment are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ap.trg_supplier_invoice_kept ON ap.supplier_invoice AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT'))
        THROW 52105, 'Supplier invoices are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER bill.trg_billing_statement_kept ON bill.billing_statement AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND bill_no IS NULL))
        THROW 52106, 'Bills are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER bill.trg_payment_kept ON bill.payment AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52107, 'Customer payments are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_receipt_kept ON cash.receipt AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52108, 'Official receipts are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_order_of_payment_kept ON cash.order_of_payment AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52109, 'Orders of payment are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_deposit_kept ON cash.deposit AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52110, 'Deposit slips are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_fund_transfer_kept ON cash.fund_transfer AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52111, 'Fund transfers are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_pcv_kept ON cash.petty_cash_voucher AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52112, 'Petty cash vouchers are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER cash.trg_dishonored_check_kept ON cash.dishonored_check AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52113, 'Notices of dishonored checks are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER chk.trg_check_kept ON chk.[check] AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52114, 'Checks are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ar.trg_receivable_kept ON ar.receivable AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'OPEN' AND open_amount = amount))
        THROW 52115, 'Receivables are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ar.trg_remittance_kept ON ar.remittance AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52116, 'Remittances are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ar.trg_cash_advance_kept ON ar.cash_advance AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52117, 'Cash advances are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ar.trg_liquidation_kept ON ar.liquidation AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52118, 'Liquidation reports are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER ar.trg_write_off_kept ON ar.write_off AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52119, 'Write-offs are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER fa.trg_asset_kept ON fa.asset AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'PENDING' AND property_no IS NULL))
        THROW 52120, 'Property records are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER fa.trg_asset_event_kept ON fa.asset_event AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52121, 'Property events are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER fa.trg_disposal_kept ON fa.disposal AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND doc_no IS NULL))
        THROW 52122, 'Property disposals are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER fa.trg_property_transfer_kept ON fa.property_transfer AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND doc_no IS NULL))
        THROW 52123, 'Property transfers are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER inv.trg_iar_kept ON inv.iar AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND iar_no IS NULL))
        THROW 52124, 'Inspection and acceptance reports are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER inv.trg_stock_document_kept ON inv.stock_document AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND doc_no IS NULL))
        THROW 52125, 'Stock documents are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER inv.trg_ris_kept ON inv.ris AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND ris_no IS NULL))
        THROW 52126, 'Requisition and issue slips are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER procurement.trg_purchase_request_kept ON procurement.purchase_request AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND pr_no IS NULL))
        THROW 52127, 'Purchase requests are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER procurement.trg_purchase_order_kept ON procurement.purchase_order AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted WHERE NOT (status = 'DRAFT' AND po_no IS NULL))
        THROW 52128, 'Purchase orders are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER bud.trg_budget_line_kept ON bud.budget_line AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52129, 'Budget lines are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER bud.trg_budget_amendment_kept ON bud.budget_amendment AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52130, 'Budget amendments are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER rpt.trg_leave_accrual_kept ON rpt.leave_accrual AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52131, 'Leave valuations are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER rpt.trg_income_tax_kept ON rpt.income_tax AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52132, 'Income tax computations are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER rpt.trg_statement_version_kept ON rpt.statement_version AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52133, 'Financial statement formats are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER doc.trg_print_log_kept ON doc.print_log AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52134, 'The print log are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER imp.trg_import_job_kept ON imp.import_job AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52135, 'Uploaded files are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER brec.trg_reconciliation_kept ON brec.reconciliation AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52136, 'Bank reconciliations are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER rev.trg_sales_line_kept ON rev.sales_line AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52137, 'Sales reports are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER rev.trg_reallocation_kept ON rev.reallocation AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52138, 'Revenue reallocations are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

CREATE TRIGGER coa.trg_audit_notice_kept ON coa.audit_notice AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52139, 'COA notices are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

-- 6. Permissions and roles: the records officer keeps the schedule, the archive and the disposal requests; another
-- person approves; COA's auditor is told of every disposal.
INSERT INTO iam.permission (code, module, description) VALUES
    ('ops:retention:manage', 'operations', N'Propose retention schedule versions, record post-audited years, archive and restore records, request disposals'),
    ('ops:retention:approve', 'operations', N'Approve retention schedule versions and records disposal requests'),
    ('ops:retention:witness', 'operations', N'Be notified of approved records disposals as the COA auditor (witness)');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'RECORDS_OFFICER', N'Records Officer', N'Keeps the records retention schedule, archives records and prepares disposal requests (RA 9470; NAP GRDS).', 1, 0),
    (NEWID(), 'RECORDS_APPROVER', N'Records Disposal Approver', N'Approves the retention schedule and records disposal requests (records management committee).', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('RECORDS_OFFICER', 'ops:retention:read'), ('RECORDS_OFFICER', 'ops:retention:hold'), ('RECORDS_OFFICER', 'ops:retention:manage'),
    ('RECORDS_APPROVER', 'ops:retention:read'), ('RECORDS_APPROVER', 'ops:retention:hold'), ('RECORDS_APPROVER', 'ops:retention:approve'),
    ('AUDITOR', 'ops:retention:witness')) m (code, p) ON m.code = r.code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('RECORDS_OFFICER', 'RECORDS_APPROVER', N'Records Officer and Records Disposal Approver cannot be held by the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;
