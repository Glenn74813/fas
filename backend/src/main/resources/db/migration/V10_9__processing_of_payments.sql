-- Increment 89, processing of payments (TOR 13.1-13.17). Requests for Payment name their kind of claim and file their
-- supporting documents by kind (COA Circular 2012-001 checklist), billings carry the date PCSO received them (13.12),
-- each voucher states its source of funds (13.6), approved time extensions move a PO's delivery date for late-delivery
-- penalties (13.13, 13.14), and transmittal slips are numbered records of the vouchers sent on and their receipt (13.15).

-- 13.1: the kind of claim of a Request for Payment, which decides the supporting documents it needs (ap.claim-types,
-- or the built-in COA Circular 2012-001 list until PCSO approves its own).
ALTER TABLE ap.payment_request ADD claim_type NVARCHAR(30) NULL; -- the kind of claim (code in ap.claim-types or the built-in COA Circular 2012-001 list)
GO

-- 13.12: the date PCSO received each supplier billing, from which its age is counted until it is paid.
ALTER TABLE ap.payment_request_billing ADD received_date DATE NULL; -- the date PCSO received the billing (TOR 13.12); NULL = the request date
ALTER TABLE ap.dv_billing ADD received_date DATE NULL; -- the date PCSO received the billing (TOR 13.12), carried from the request or invoice; NULL = the voucher's preparation date
GO

-- 13.6: the source of funds of a voucher, beside its fund and the budget lines its charges consumed: the Budget
-- Utilization Request and Status (BURS, the obligation document of a GOCC) number from the budget office, the allotment
-- class and the funding source. One row per voucher, kept by the AP clerk until the voucher is approved.
CREATE TABLE ap.dv_funding (
    dv_id           BIGINT        NOT NULL CONSTRAINT pk_dv_funding PRIMARY KEY CONSTRAINT fk_dv_funding_dv REFERENCES ap.disbursement_voucher (id), -- the voucher
    obligation_no   NVARCHAR(60)  NULL, -- the BURS (or ORS) number the budget office gave the obligation
    allotment_class NVARCHAR(10)  NULL CONSTRAINT ck_dv_funding_class CHECK (allotment_class IN ('PS', 'MOOE', 'CO', 'FINEX')), -- Personnel Services, MOOE, Capital Outlay or Financial Expenses
    funding_source  NVARCHAR(200) NOT NULL, -- where the money comes from, e.g. "Charity Fund: 30% share of net lotto receipts"
    recorded_by     BIGINT        NOT NULL CONSTRAINT fk_dv_funding_user REFERENCES iam.fas_user (id), -- who recorded it last
    recorded_at     DATETIME2(3)  NOT NULL, -- when it was recorded last
    row_version     BIGINT        NOT NULL -- optimistic locking
);
GO

-- 13.13, 13.14: a time extension, force majeure or work suspension granted on a purchase order. Once approved by
-- someone other than who recorded it, its days move the PO's delivery date for the late-delivery penalty (RA 12009 IRR
-- Sec. 71.1.4: the delivery period is "inclusive of duly granted time extensions").
CREATE TABLE ap.delivery_extension (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_delivery_extension PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_delivery_extension_public UNIQUE,
    po_id           BIGINT           NOT NULL CONSTRAINT fk_delivery_extension_po REFERENCES procurement.purchase_order (id), -- the purchase order extended
    kind            NVARCHAR(16)     NOT NULL CONSTRAINT ck_delivery_extension_kind CHECK (kind IN ('TIME_EXTENSION', 'FORCE_MAJEURE', 'SUSPENSION')), -- the ground of the extension
    days            INT              NOT NULL CONSTRAINT ck_delivery_extension_days CHECK (days BETWEEN 1 AND 365), -- calendar days added to the delivery date
    reference       NVARCHAR(100)    NOT NULL, -- the extension order, notice or document granting it
    reason          NVARCHAR(1000)   NOT NULL, -- why it was granted
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_delivery_extension_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')), -- only APPROVED counts
    recorded_by     BIGINT           NOT NULL CONSTRAINT fk_delivery_extension_recorder REFERENCES iam.fas_user (id), -- the AP clerk who recorded it
    recorded_at     DATETIME2(3)     NOT NULL, -- when it was recorded
    decided_by      BIGINT           NULL CONSTRAINT fk_delivery_extension_decider REFERENCES iam.fas_user (id), -- who approved or rejected it
    decided_at      DATETIME2(3)     NULL, -- when it was decided
    decision_reason NVARCHAR(1000)   NULL, -- the approver's remarks
    row_version     BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT ck_delivery_extension_sod CHECK (decided_by IS NULL OR decided_by <> recorded_by)
);
CREATE INDEX ix_delivery_extension_po ON ap.delivery_extension (po_id, status);
GO

-- 13.15: a transmittal slip: the numbered record of vouchers sent from one office to another (e.g. Accounting to the
-- Cash Division for payment, or to the COA auditor), with the receiving office's acknowledgment.
CREATE TABLE ap.transmittal (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_transmittal PRIMARY KEY,
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_transmittal_public UNIQUE,
    transmittal_no      NVARCHAR(30)     NOT NULL CONSTRAINT uq_transmittal_no UNIQUE, -- TS-yyyy-nnnnn, consecutive per year
    slip_date           DATE             NOT NULL, -- the date it was sent
    from_office         NVARCHAR(200)    NOT NULL, -- the sending office
    to_office           NVARCHAR(200)    NOT NULL, -- the receiving office
    purpose             NVARCHAR(500)    NOT NULL, -- e.g. for payment, for audit, for signature
    remarks             NVARCHAR(1000)   NULL, -- any note to the receiving office
    status              NVARCHAR(12)     NOT NULL CONSTRAINT ck_transmittal_status CHECK (status IN ('TRANSMITTED', 'RECEIVED')), -- RECEIVED once acknowledged
    prepared_by         BIGINT           NOT NULL CONSTRAINT fk_transmittal_preparer REFERENCES iam.fas_user (id), -- who sent it
    prepared_at         DATETIME2(3)     NOT NULL, -- when it was recorded
    received_by_name    NVARCHAR(200)    NULL, -- the person of the receiving office who signed for it
    received_at         DATETIME2(3)     NULL, -- when the receiving office received it
    receipt_recorded_by BIGINT           NULL CONSTRAINT fk_transmittal_receipt_user REFERENCES iam.fas_user (id), -- who recorded the acknowledgment
    row_version         BIGINT           NOT NULL -- optimistic locking
);
CREATE INDEX ix_transmittal_date ON ap.transmittal (slip_date);
GO

-- The vouchers on a transmittal slip, in order, with the number of documents attached to each as sent.
CREATE TABLE ap.transmittal_item (
    transmittal_id BIGINT        NOT NULL CONSTRAINT fk_transmittal_item_slip REFERENCES ap.transmittal (id), -- the slip
    line_no        INT           NOT NULL, -- the order on the slip
    dv_id          BIGINT        NOT NULL CONSTRAINT fk_transmittal_item_dv REFERENCES ap.disbursement_voucher (id), -- the voucher sent
    attachments    INT           NOT NULL CONSTRAINT ck_transmittal_item_attachments CHECK (attachments >= 0), -- supporting documents sent with it
    remarks        NVARCHAR(500) NULL, -- a note on this voucher
    CONSTRAINT pk_transmittal_item PRIMARY KEY (transmittal_id, line_no)
);
CREATE INDEX ix_transmittal_item_dv ON ap.transmittal_item (dv_id);
GO
