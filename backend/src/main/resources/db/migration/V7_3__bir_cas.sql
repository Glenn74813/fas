-- BIR registration of the system as a computerized accounting system (RMC 5-2021 Annex B; RR 9-2009; RR 7-2024).
-- The keys only: PCSO approves the values (its registered name, address, TIN, Acknowledgment Certificate) under
-- Administration › Settings. Printouts and invoices show them in their BIR header and footer.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bir.taxpayer-name', N'Registered name of the taxpayer as on BIR Form 2303, printed on books, reports and invoices', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bir.registered-address', N'Registered address where the books and reports are generated, as on BIR Form 2303', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bir.tin', N'The TIN line printed on books, reports and invoices, e.g. "VAT REG TIN 000-000-000-00000" (nine-digit TIN and branch code)', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bir.acknowledgment-certificate', N'BIR Acknowledgment Certificate of the system: its number, printed at the bottom of invoices', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bir.acknowledgment-date', N'Date the BIR issued the Acknowledgment Certificate (YYYY-MM-DD)', 'DATE', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('bir.invoice-series', N'Series range of invoices covered by the Acknowledgment Certificate, printed at the bottom of invoices', 'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- The input VAT shown in the Purchase Journal for invoices of VAT-registered suppliers (Annex B item 3.d.ix):
-- the rate PCSO approves, e.g. 0.12; the amount is the invoice total × rate ÷ (1 + rate). No rate is built in.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.input-vat-rate', N'VAT rate used to show the input VAT included in invoices of VAT-registered suppliers (e.g. 0.12)', 'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- Credit and debit notes on bills (RMC 5-2021 Annex B item 12): supplementary documents with their own number series
-- (BILL_CREDIT_NOTE, BILL_DEBIT_NOTE, set up by PCSO), approved by a second person. A credit note settles part of the
-- bill and reverses revenue and output tax; a debit note charges more through a new bill linked to it.
CREATE TABLE bill.adjustment_note (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_adj_note PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_adj_note_public UNIQUE,
    kind                 NVARCHAR(6)      NOT NULL CONSTRAINT ck_adj_note_kind CHECK (kind IN ('CREDIT', 'DEBIT')),
    note_no              NVARCHAR(60)     NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    bill_id              BIGINT           NOT NULL CONSTRAINT fk_adj_note_bill REFERENCES bill.billing_statement (id),
    customer_id          BIGINT           NOT NULL CONSTRAINT fk_adj_note_customer REFERENCES bill.customer (id),
    note_date            DATE             NOT NULL,
    reason               NVARCHAR(1000)   NOT NULL,
    net_amount           DECIMAL(19,4)    NOT NULL,
    tax_amount           DECIMAL(19,4)    NOT NULL,
    total                DECIMAL(19,4)    NOT NULL CONSTRAINT ck_adj_note_total CHECK (total > 0),
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_adj_note_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    debit_bill_id        BIGINT           NULL CONSTRAINT fk_adj_note_debit_bill REFERENCES bill.billing_statement (id),
    journal_id           UNIQUEIDENTIFIER NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_adj_note_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    decided_at           DATETIME2(3)     NULL,
    row_version          BIGINT           NOT NULL
);
CREATE INDEX ix_adj_note_bill ON bill.adjustment_note (bill_id);
CREATE UNIQUE INDEX uq_adj_note_no ON bill.adjustment_note (note_no) WHERE note_no IS NOT NULL;

INSERT INTO iam.permission (code, module, description) VALUES
    ('bill:note:approve', 'billing', N'Approve credit and debit notes on bills');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'bill:note:approve' FROM iam.role r WHERE r.code = 'BILLING_SUPERVISOR';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BILL_NOTE', N'Credit or debit note', N'A credit or debit note adjusting a finalized bill (RMC 5-2021 Annex B item 12)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V7_3',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'BILL_NOTE';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Note approval', 'bill:note:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'BILL_NOTE' AND v.version_no = 1;
