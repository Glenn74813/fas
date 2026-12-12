-- Increment 60: e-invoices as the BIR defines them (RMC 98-2026): in the BIR's structured format, transmitted to the
-- buyer electronically, and extractable for the BIR's Electronic Invoicing System (EIS API guide, JSON format 2.1).
-- Cashier receipts join the same queue.

-- The queue keeps, beside the system's own data of a document, the documents as the BIR's EIS reads them (one JSON per
-- transaction classification), their EIS unique IDs and the submit ID under which they were transmitted.
ALTER TABLE bill.eis_submission DROP CONSTRAINT ck_eis_doc;
ALTER TABLE bill.eis_submission ADD CONSTRAINT ck_eis_doc CHECK (doc_type IN ('BILL', 'E_INVOICE', 'E_RECEIPT', 'CASH_RCPT'));
ALTER TABLE bill.eis_submission ADD
    bir_json        NVARCHAR(MAX)    NULL,   -- JSON list of the documents in the BIR's format
    eis_unique_ids  NVARCHAR(400)    NULL,   -- their EIS unique invoice IDs, comma-separated
    submit_id       NVARCHAR(40)     NULL;   -- the submit ID of the transmission, to ask the BIR for its result
GO

-- An e-invoice, e-receipt, e-bill or cashier receipt made available to its buyer: a private link for viewing it online
-- (also printed on the document as a QR code) and the e-mail that carried the link. One row per document.
CREATE TABLE bill.e_delivery (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_e_delivery PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_e_delivery_public UNIQUE,
    doc_type        NVARCHAR(10)     NOT NULL CONSTRAINT ck_e_delivery_doc CHECK (doc_type IN ('BILL', 'E_INVOICE', 'E_RECEIPT', 'CASH_RCPT')),
    doc_public_id   UNIQUEIDENTIFIER NOT NULL,
    doc_no          NVARCHAR(60)     NOT NULL,
    token           NVARCHAR(64)     NOT NULL CONSTRAINT uq_e_delivery_token UNIQUE,   -- the secret part of the link
    recipient_name  NVARCHAR(300)    NOT NULL,
    email           NVARCHAR(254)    NULL,
    content         NVARCHAR(MAX)    NOT NULL,       -- the document as issued (JSON), shown by the online view
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_e_delivery_status CHECK (status IN ('NOT_SENT', 'PENDING', 'SENT', 'FAILED')),
    simulated       BIT              NOT NULL CONSTRAINT df_e_delivery_sim DEFAULT 0,  -- sent by the simulator, not a real mail service
    attempts        INT              NOT NULL,
    last_error      NVARCHAR(1000)   NULL,
    sent_at         DATETIME2(3)     NULL,
    view_count      INT              NOT NULL,
    last_viewed_at  DATETIME2(3)     NULL,
    cancelled       BIT              NOT NULL CONSTRAINT df_e_delivery_cancelled DEFAULT 0,
    cancel_reason   NVARCHAR(1000)   NULL,
    created_at      DATETIME2(3)     NOT NULL,
    updated_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT uq_e_delivery_doc UNIQUE (doc_type, doc_public_id)
);
CREATE INDEX ix_e_delivery_pending ON bill.e_delivery (status, updated_at);
GO

-- The payor's e-mail address, so the cashier's receipt reaches the payor electronically.
ALTER TABLE cash.order_of_payment ADD payor_email NVARCHAR(254) NULL;
ALTER TABLE cash.receipt ADD payor_email NVARCHAR(254) NULL;
GO

UPDATE cfg.config_key SET description = N'PCSO as seller on e-documents: JSON {"tin", "name", "address", "branchCode"} as registered with BIR; optional "businessName", "email", "vatRegistered" (false for a non-VAT taxpayer) and "ptiNumber" (the Permit to Issue electronic invoices, printed on every e-invoice)'
WHERE config_key = 'bill.seller';

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bill.cashier-tax-codes', N'Tax on cashier collections for the BIR: JSON object of nature of collection to a code of bill.tax-rates, e.g. {"RENT": "VAT"}; the collected amount includes the tax. A nature not listed is VAT-exempt', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
