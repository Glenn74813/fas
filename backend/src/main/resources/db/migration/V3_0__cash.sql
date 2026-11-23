-- Phase 3: cash management - bank accounts, orders of payment, receipts, deposits, fund transfers (TOR 10).
-- Every posting goes through PostingApi with accounts from approved posting rules (G §4); none are seeded.

CREATE SCHEMA cash;
GO

-- Bank accounts with their fund and GL cash account (TOR 10.1.15, 10.2.2). Created and changed only after approval.
CREATE TABLE cash.bank_account (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bank_account PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bank_account_public UNIQUE,
    code           NVARCHAR(30)     NOT NULL CONSTRAINT uq_bank_account_code UNIQUE,
    bank_name      NVARCHAR(200)    NOT NULL,
    branch         NVARCHAR(200)    NULL,
    account_name   NVARCHAR(300)    NOT NULL,
    account_number NVARCHAR(40)     NOT NULL,
    account_type   NVARCHAR(10)     NOT NULL CONSTRAINT ck_ba_type CHECK (account_type IN ('CURRENT', 'SAVINGS')),
    fund_code      NVARCHAR(30)     NOT NULL CONSTRAINT fk_ba_fund REFERENCES org.fund (code),
    org_unit_id    BIGINT           NOT NULL CONSTRAINT fk_ba_unit REFERENCES org.org_unit (id),
    gl_account_code NVARCHAR(50)    NOT NULL,                 -- the cash-in-bank account this bank account posts to
    status         NVARCHAR(10)     NOT NULL CONSTRAINT ck_ba_status CHECK (status IN ('ACTIVE', 'CLOSED')),
    created_at     DATETIME2(3)     NOT NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT uq_ba_number UNIQUE (bank_name, account_number)
);

CREATE TABLE cash.bank_account_request (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_bank_account_request PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bar_public UNIQUE,
    bank_account_code NVARCHAR(30)   NOT NULL,
    change_type     NVARCHAR(10)     NOT NULL CONSTRAINT ck_bar_type CHECK (change_type IN ('OPEN', 'CLOSE')),
    payload_json    NVARCHAR(MAX)    NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_bar_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    reason          NVARCHAR(1000)   NOT NULL,
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_bar_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_bar_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- Pre-numbered order of payment (TOR 10.2.1): what the payor must pay, and for what.
CREATE TABLE cash.order_of_payment (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_order_of_payment PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_op_public UNIQUE,
    op_no         NVARCHAR(60)     NOT NULL CONSTRAINT uq_op_no UNIQUE,
    fund_code     NVARCHAR(30)     NOT NULL CONSTRAINT fk_op_fund REFERENCES org.fund (code),
    org_unit_id   BIGINT           NOT NULL CONSTRAINT fk_op_unit REFERENCES org.org_unit (id),
    payor_name    NVARCHAR(300)    NOT NULL,
    payor_address NVARCHAR(500)    NULL,
    payor_tin     NVARCHAR(20)     NULL,
    op_date       DATE             NOT NULL,
    reference     NVARCHAR(100)    NULL,
    total_amount  DECIMAL(19,4)    NOT NULL CONSTRAINT ck_op_total CHECK (total_amount > 0),
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_op_status CHECK (status IN ('OPEN', 'PAID', 'CANCELLED')),
    issued_by     BIGINT           NOT NULL CONSTRAINT fk_op_issuer REFERENCES iam.fas_user (id),
    issued_at     DATETIME2(3)     NOT NULL,
    cancel_reason NVARCHAR(1000)   NULL,
    row_version   BIGINT           NOT NULL
);

CREATE TABLE cash.order_of_payment_line (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_op_line PRIMARY KEY,
    op_id       BIGINT          NOT NULL CONSTRAINT fk_opl_op REFERENCES cash.order_of_payment (id),
    line_no     INT             NOT NULL,
    nature      NVARCHAR(40)    NOT NULL,          -- nature of collection = posting-rule subtype of COLLECTION/REVENUE
    description NVARCHAR(500)   NULL,
    amount      DECIMAL(19,4)   NOT NULL CONSTRAINT ck_opl_amount CHECK (amount > 0),
    CONSTRAINT uq_opl UNIQUE (op_id, line_no)
);

-- Receipts issued by the cashier against an order of payment (TOR 10.2.1-10.2.5).
CREATE TABLE cash.receipt (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_receipt PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_receipt_public UNIQUE,
    receipt_no      NVARCHAR(60)     NOT NULL CONSTRAINT uq_receipt_no UNIQUE,
    number_allocation_id UNIQUEIDENTIFIER NOT NULL,
    op_id           BIGINT           NOT NULL CONSTRAINT fk_receipt_op REFERENCES cash.order_of_payment (id),
    fund_code       NVARCHAR(30)     NOT NULL,
    org_unit_id     BIGINT           NOT NULL,
    payor_name      NVARCHAR(300)    NOT NULL,
    payor_address   NVARCHAR(500)    NULL,
    payor_tin       NVARCHAR(20)     NULL,
    receipt_date    DATE             NOT NULL,
    total_amount    DECIMAL(19,4)    NOT NULL CONSTRAINT ck_receipt_total CHECK (total_amount > 0),
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_receipt_status CHECK (status IN ('ISSUED', 'CANCEL_PENDING', 'CANCELLED')),
    cashier_id      BIGINT           NOT NULL CONSTRAINT fk_receipt_cashier REFERENCES iam.fas_user (id),
    issued_at       DATETIME2(3)     NOT NULL,
    journal_id      UNIQUEIDENTIFIER NULL,
    deposit_id      BIGINT           NULL,
    cancel_reason   NVARCHAR(1000)   NULL,
    cancel_journal_id UNIQUEIDENTIFIER NULL,
    row_version     BIGINT           NOT NULL
);
-- One live receipt per order of payment.
CREATE UNIQUE INDEX uq_receipt_op ON cash.receipt (op_id) WHERE status <> 'CANCELLED';
CREATE INDEX ix_receipt_undeposited ON cash.receipt (fund_code, status, deposit_id);

CREATE TABLE cash.receipt_payment (
    id         BIGINT IDENTITY NOT NULL CONSTRAINT pk_receipt_payment PRIMARY KEY,
    receipt_id BIGINT          NOT NULL CONSTRAINT fk_rp_receipt REFERENCES cash.receipt (id),
    method     NVARCHAR(10)    NOT NULL CONSTRAINT ck_rp_method CHECK (method IN ('CASH', 'CHECK')),
    amount     DECIMAL(19,4)   NOT NULL CONSTRAINT ck_rp_amount CHECK (amount > 0),
    check_no   NVARCHAR(30)    NULL,
    check_bank NVARCHAR(200)   NULL,
    check_date DATE            NULL,
    CONSTRAINT ck_rp_check CHECK (method = 'CASH' OR (check_no IS NOT NULL AND check_bank IS NOT NULL AND check_date IS NOT NULL))
);

-- Deposits of undeposited collections to a bank account of the same fund (TOR 10.2.6, 10.2.7).
CREATE TABLE cash.deposit (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_deposit PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_deposit_public UNIQUE,
    deposit_no      NVARCHAR(60)     NOT NULL CONSTRAINT uq_deposit_no UNIQUE,
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_deposit_bank REFERENCES cash.bank_account (id),
    fund_code       NVARCHAR(30)     NOT NULL,
    deposit_date    DATE             NOT NULL,
    total_cash      DECIMAL(19,4)    NOT NULL,
    total_check     DECIMAL(19,4)    NOT NULL,
    total_amount    DECIMAL(19,4)    NOT NULL CONSTRAINT ck_deposit_total CHECK (total_amount > 0),
    journal_id      UNIQUEIDENTIFIER NOT NULL,
    created_by      BIGINT           NOT NULL CONSTRAINT fk_deposit_creator REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_deposit_sum CHECK (total_amount = total_cash + total_check)
);
ALTER TABLE cash.receipt ADD CONSTRAINT fk_receipt_deposit FOREIGN KEY (deposit_id) REFERENCES cash.deposit (id);

-- Transfers between bank accounts, e.g. from the main collection account to the Operating, Charity and Prize
-- current accounts (TOR 10.1.15). Posted only after approval.
CREATE TABLE cash.fund_transfer (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fund_transfer PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fund_transfer_public UNIQUE,
    from_account_id BIGINT           NOT NULL CONSTRAINT fk_ft_from REFERENCES cash.bank_account (id),
    to_account_id   BIGINT           NOT NULL CONSTRAINT fk_ft_to REFERENCES cash.bank_account (id),
    amount          DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ft_amount CHECK (amount > 0),
    transfer_date   DATE             NOT NULL,
    reference       NVARCHAR(100)    NULL,
    reason          NVARCHAR(1000)   NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_ft_status CHECK (status IN ('PENDING_APPROVAL', 'POSTED', 'REJECTED', 'WITHDRAWN')),
    journal_id      UNIQUEIDENTIFIER NULL,
    requested_by    BIGINT           NOT NULL CONSTRAINT fk_ft_requester REFERENCES iam.fas_user (id),
    requested_at    DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_ft_accounts CHECK (from_account_id <> to_account_id),
    CONSTRAINT ck_ft_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('cash:bank:read', 'cashmanagement', N'View bank accounts (numbers masked)'),
    ('cash:bank:manage', 'cashmanagement', N'Request opening or closing bank accounts'),
    ('cash:bank:approve', 'cashmanagement', N'Approve bank account changes'),
    ('cash:op:issue', 'cashmanagement', N'Issue and cancel orders of payment'),
    ('cash:receipt:issue', 'cashmanagement', N'Collect payments and issue receipts (cashier)'),
    ('cash:receipt:cancel_approve', 'cashmanagement', N'Approve cancellation of receipts'),
    ('cash:deposit:create', 'cashmanagement', N'Record deposits of collections'),
    ('cash:transfer:request', 'cashmanagement', N'Request fund transfers between bank accounts'),
    ('cash:transfer:approve', 'cashmanagement', N'Approve fund transfers'),
    ('cash:report:read', 'cashmanagement', N'Collections, deposits and cash reports');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'COLLECTING_OFFICER', N'Collecting / Billing Officer', N'Issues orders of payment.', 1, 0),
    (NEWID(), 'CASHIER', N'Cashier', N'Collects payments, issues receipts, records deposits.', 1, 0),
    (NEWID(), 'TREASURY_OFFICER', N'Treasury Officer', N'Requests bank accounts and fund transfers; cash reports.', 1, 0),
    (NEWID(), 'TREASURER', N'Treasurer / Cash Division Head', N'Approves receipt cancellations, fund transfers and bank accounts.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('COLLECTING_OFFICER', 'cash:op:issue'), ('COLLECTING_OFFICER', 'cash:report:read'), ('COLLECTING_OFFICER', 'org:unit:read'),
    ('CASHIER', 'cash:receipt:issue'), ('CASHIER', 'cash:deposit:create'), ('CASHIER', 'cash:bank:read'),
    ('CASHIER', 'cash:report:read'), ('CASHIER', 'org:unit:read'),
    ('TREASURY_OFFICER', 'cash:bank:read'), ('TREASURY_OFFICER', 'cash:bank:manage'), ('TREASURY_OFFICER', 'cash:transfer:request'),
    ('TREASURY_OFFICER', 'cash:report:read'), ('TREASURY_OFFICER', 'org:unit:read'), ('TREASURY_OFFICER', 'acct:coa:read'),
    ('TREASURER', 'cash:bank:read'), ('TREASURER', 'cash:bank:approve'), ('TREASURER', 'cash:receipt:cancel_approve'),
    ('TREASURER', 'cash:transfer:approve'), ('TREASURER', 'cash:report:read'), ('TREASURER', 'org:unit:read'),
    ('TREASURER', 'wf:delegation:create'),
    ('AUDITOR', 'cash:bank:read'), ('AUDITOR', 'cash:report:read'),
    ('ACCOUNTANT', 'cash:report:read'), ('CHIEF_ACCOUNTANT', 'cash:report:read')
) AS m (role_code, p) ON r.code = m.role_code;

-- Issuing orders of payment and collecting them are separate duties; so are cashiering and approving cancellations.
INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-03',
       CASE WHEN a.id < b.id THEN a.id ELSE b.id END,
       CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Collecting Officer (issues orders of payment) and Cashier (collects them) cannot be the same person'
FROM iam.role a, iam.role b WHERE a.code = 'COLLECTING_OFFICER' AND b.code = 'CASHIER';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CASH_BANK_ACCOUNT', N'Bank account', N'Opening or closing a bank account', 0),
    (NEWID(), 'CASH_RECEIPT_CANCEL', N'Receipt cancellation', N'Cancelling an issued receipt', 0),
    (NEWID(), 'CASH_FUND_TRANSFER', N'Fund transfer', N'Transfer between bank accounts', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V3_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('CASH_BANK_ACCOUNT', 'CASH_RECEIPT_CANCEL', 'CASH_FUND_TRANSFER');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('CASH_BANK_ACCOUNT', N'Treasurer approval', 'cash:bank:approve'),
             ('CASH_RECEIPT_CANCEL', N'Treasurer approval', 'cash:receipt:cancel_approve'),
             ('CASH_FUND_TRANSFER', N'Treasurer approval', 'cash:transfer:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
