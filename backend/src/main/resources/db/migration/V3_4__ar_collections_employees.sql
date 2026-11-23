-- Phase 3: the rest of accounts receivable (TOR 25.1.11, 25.1.17-19, 25.3, 25.4) and prize forfeitures (TOR 19.11).
-- Penalty rules, letter templates, the claim period and budget-exempt accounts are approved settings (G §7); none is seeded.

-- Manual fees charged to an agent, posted after approval (TOR 25.1.11). Automatic penalties go straight to ar.receivable.
CREATE TABLE ar.fee_charge (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fee_charge PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fee_public UNIQUE,
    agent_id     BIGINT           NOT NULL CONSTRAINT fk_fee_agent REFERENCES ar.agent (id),
    rule_code    NVARCHAR(30)     NOT NULL,
    fund_code    NVARCHAR(30)     NOT NULL,
    category     NVARCHAR(30)     NOT NULL,
    amount       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_fee_amount CHECK (amount > 0),
    charge_date  DATE             NOT NULL,
    reason       NVARCHAR(1000)   NOT NULL,
    rule_version UNIQUEIDENTIFIER NOT NULL,
    status       NVARCHAR(10)     NOT NULL CONSTRAINT ck_fee_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'WITHDRAWN')),
    journal_id   UNIQUEIDENTIFIER NULL,
    requested_by BIGINT           NOT NULL,
    requested_at DATETIME2(3)     NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL
);

-- Employees who owe PCSO (TOR 25.4): kept here until the HRIS employee master is integrated (CL-034).
CREATE TABLE ar.employee (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_employee PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_employee_public UNIQUE,
    employee_no       NVARCHAR(30)     NOT NULL CONSTRAINT uq_employee_no UNIQUE,
    name              NVARCHAR(300)    NOT NULL,
    org_unit_id       BIGINT           NOT NULL CONSTRAINT fk_emp_unit REFERENCES org.org_unit (id),
    position          NVARCHAR(200)    NULL,
    email             NVARCHAR(200)    NULL,
    payee_supplier_id BIGINT           NULL CONSTRAINT fk_emp_payee REFERENCES sup.supplier (id),   -- the employee as payee of vouchers
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_emp_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at        DATETIME2(3)     NOT NULL,
    updated_at        DATETIME2(3)     NOT NULL,
    row_version       BIGINT           NOT NULL
);

-- Cash advances to officers and employees (TOR 25.4.1), paid through a disbursement voucher.
CREATE TABLE ar.cash_advance (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cash_advance PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ca_public UNIQUE,
    ca_no                NVARCHAR(60)     NOT NULL CONSTRAINT uq_ca_no UNIQUE,
    number_allocation_id UNIQUEIDENTIFIER NOT NULL,
    employee_id          BIGINT           NOT NULL CONSTRAINT fk_ca_employee REFERENCES ar.employee (id),
    fund_code            NVARCHAR(30)     NOT NULL CONSTRAINT fk_ca_fund REFERENCES org.fund (code),
    org_unit_id          BIGINT           NOT NULL CONSTRAINT fk_ca_unit REFERENCES org.org_unit (id),
    purpose              NVARCHAR(1000)   NOT NULL,
    amount               DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ca_amount CHECK (amount > 0),
    ca_date              DATE             NOT NULL,
    liquidation_due      DATE             NOT NULL,
    advance_account      NVARCHAR(50)     NOT NULL,
    dv_id                UNIQUEIDENTIFIER NOT NULL,
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_ca_status CHECK (status IN ('UNPAID', 'OUTSTANDING', 'LIQUIDATED', 'CANCELLED')),
    liquidated_amount    DECIMAL(19,4)    NOT NULL,
    refunded_amount      DECIMAL(19,4)    NOT NULL,
    granted_on           DATE             NULL,
    created_by           BIGINT           NOT NULL,
    created_at           DATETIME2(3)     NOT NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_ca_due CHECK (liquidation_due >= ca_date),
    CONSTRAINT ck_ca_settled CHECK (liquidated_amount >= 0 AND refunded_amount >= 0 AND liquidated_amount + refunded_amount <= amount)
);
CREATE INDEX ix_ca_employee ON ar.cash_advance (employee_id, status);
CREATE INDEX ix_ca_dv ON ar.cash_advance (dv_id);

-- Liquidation of a cash advance: expenses supported by documents, and any cash refunded (TOR 25.4.1).
CREATE TABLE ar.liquidation (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_liquidation PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_liq_public UNIQUE,
    cash_advance_id   BIGINT           NOT NULL CONSTRAINT fk_liq_ca REFERENCES ar.cash_advance (id),
    liquidation_date  DATE             NOT NULL,
    refund_amount     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_liq_refund CHECK (refund_amount >= 0),
    refund_reference  NVARCHAR(60)     NULL,      -- receipt number of the cash returned
    budget_acknowledgement NVARCHAR(1000) NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_liq_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'WITHDRAWN')),
    journal_id        UNIQUEIDENTIFIER NULL,
    submitted_by      BIGINT           NOT NULL,
    submitted_at      DATETIME2(3)     NOT NULL,
    decided_by        BIGINT           NULL,
    decided_at        DATETIME2(3)     NULL,
    row_version       BIGINT           NOT NULL
);

CREATE TABLE ar.liquidation_line (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_liquidation_line PRIMARY KEY,
    liquidation_id BIGINT          NOT NULL CONSTRAINT fk_ll_liq REFERENCES ar.liquidation (id),
    line_no        INT             NOT NULL,
    account_code   NVARCHAR(50)    NOT NULL,
    description    NVARCHAR(500)   NULL,
    document_ref   NVARCHAR(100)   NULL,          -- official receipt / invoice supporting the expense
    amount         DECIMAL(19,4)   NOT NULL CONSTRAINT ck_ll_amount CHECK (amount > 0),
    budget_line_id UNIQUEIDENTIFIER NULL
);
GO

-- Dunning and demand letters (TOR 25.1.17-25.1.19, 25.4.2), generated in batches and released only after approval.
CREATE TABLE ar.letter_batch (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_letter_batch PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_lb_public UNIQUE,
    kind         NVARCHAR(8)      NOT NULL CONSTRAINT ck_lb_kind CHECK (kind IN ('DUNNING', 'DEMAND')),
    debtor_type  NVARCHAR(8)      NOT NULL CONSTRAINT ck_lb_debtor CHECK (debtor_type IN ('AGENT', 'EMPLOYEE')),
    as_of        DATE             NOT NULL,
    criteria     NVARCHAR(2000)   NULL,
    template_version UNIQUEIDENTIFIER NOT NULL,
    status       NVARCHAR(16)     NOT NULL CONSTRAINT ck_lb_status CHECK (status IN ('DRAFT', 'PENDING_RELEASE', 'RELEASED', 'REJECTED')),
    created_by   BIGINT           NOT NULL,
    created_at   DATETIME2(3)     NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL
);

CREATE TABLE ar.letter (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_letter PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_letter_public UNIQUE,
    batch_id             BIGINT           NOT NULL CONSTRAINT fk_letter_batch REFERENCES ar.letter_batch (id),
    letter_no            NVARCHAR(60)     NULL,      -- assigned on release
    number_allocation_id UNIQUEIDENTIFIER NULL,
    debtor_type          NVARCHAR(8)      NOT NULL,
    debtor_id            BIGINT           NOT NULL,
    debtor_code          NVARCHAR(30)     NOT NULL,
    debtor_name          NVARCHAR(300)    NOT NULL,
    template_code        NVARCHAR(30)     NOT NULL,
    amount_due           DECIMAL(19,4)    NOT NULL,
    oldest_date          DATE             NOT NULL,
    days_overdue         INT              NOT NULL,
    subject              NVARCHAR(300)    NOT NULL,
    body                 NVARCHAR(MAX)    NOT NULL,
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_letter_status CHECK (status IN ('DRAFT', 'RELEASED', 'DISCARDED')),
    released_at          DATETIME2(3)     NULL,
    row_version          BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_letter_no ON ar.letter (letter_no) WHERE letter_no IS NOT NULL;
CREATE INDEX ix_letter_debtor ON ar.letter (debtor_type, debtor_id, template_code, oldest_date);
GO

-- Collection efforts on a debtor (TOR 25.3.1): calls, visits, letters, wage and bank garnishment, endorsement for legal action.
CREATE TABLE ar.collection_case (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_collection_case PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cc_public UNIQUE,
    debtor_type  NVARCHAR(8)      NOT NULL CONSTRAINT ck_cc_debtor CHECK (debtor_type IN ('AGENT', 'EMPLOYEE')),
    debtor_id    BIGINT           NOT NULL,
    status       NVARCHAR(8)      NOT NULL CONSTRAINT ck_cc_status CHECK (status IN ('OPEN', 'LEGAL', 'CLOSED')),
    opened_by    BIGINT           NOT NULL,
    opened_at    DATETIME2(3)     NOT NULL,
    closed_at    DATETIME2(3)     NULL,
    close_reason NVARCHAR(1000)   NULL,
    row_version  BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_cc_open ON ar.collection_case (debtor_type, debtor_id) WHERE status <> 'CLOSED';

CREATE TABLE ar.collection_action (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_collection_action PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ca_action_public UNIQUE,
    case_id       BIGINT           NOT NULL CONSTRAINT fk_cact_case REFERENCES ar.collection_case (id),
    action_type   NVARCHAR(20)     NOT NULL CONSTRAINT ck_cact_type CHECK (action_type IN
                      ('CALL', 'VISIT', 'LETTER', 'PAYMENT_ARRANGEMENT', 'WAGE_GARNISHMENT', 'BANK_GARNISHMENT', 'LEGAL_ENDORSEMENT', 'OTHER')),
    action_date   DATE             NOT NULL,
    notes         NVARCHAR(2000)   NOT NULL,
    amount        DECIMAL(19,4)    NULL,
    reference     NVARCHAR(100)    NULL,
    attachment_id UNIQUEIDENTIFIER NULL,
    recorded_by   BIGINT           NOT NULL,
    recorded_at   DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL
);
CREATE INDEX ix_cact_case ON ar.collection_action (case_id, action_date);
GO

-- Prizes won per draw and their claims, for the forfeiture report (TOR 19.11).
CREATE TABLE rev.prize (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_prize PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_prize_public UNIQUE,
    import_job     NVARCHAR(40)     NOT NULL,
    prize_ref      NVARCHAR(60)     NOT NULL CONSTRAINT uq_prize_ref UNIQUE,
    draw_date      DATE             NOT NULL,
    game_code      NVARCHAR(30)     NOT NULL,
    tier           NVARCHAR(60)     NULL,
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_prize_amount CHECK (amount > 0),
    branch_unit_id BIGINT           NULL CONSTRAINT fk_prize_branch REFERENCES org.org_unit (id),
    claimed_on     DATE             NULL,
    claim_job      NVARCHAR(40)     NULL,
    created_at     DATETIME2(3)     NOT NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_prize_claim CHECK (claimed_on IS NULL OR claimed_on >= draw_date)
);
CREATE INDEX ix_prize_open ON rev.prize (draw_date) WHERE claimed_on IS NULL;
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ar:penalty:assess', 'accountsreceivable', N'Assess penalties on overdue agent balances by the approved rules'),
    ('ar:fee:request', 'accountsreceivable', N'Request a fee charge to an agent'),
    ('ar:fee:approve', 'accountsreceivable', N'Approve fee charges'),
    ('ar:letter:generate', 'accountsreceivable', N'Generate dunning and demand letters'),
    ('ar:letter:release', 'accountsreceivable', N'Authorize the release of dunning and demand letters'),
    ('ar:collection:manage', 'accountsreceivable', N'Open collection cases and record collection activities'),
    ('ar:collection:legal', 'accountsreceivable', N'Record wage or bank garnishment and endorse accounts for legal action'),
    ('ar:employee:manage', 'accountsreceivable', N'Keep employee debtors; request cash advances; submit liquidations'),
    ('ar:liquidation:approve', 'accountsreceivable', N'Approve liquidations of cash advances'),
    ('rev:prize:upload', 'revenueallocation', N'Upload prizes won and prize claims');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'LEGAL_COLLECTION_OFFICER', N'Legal / Collection Officer', N'Records garnishment and endorses accounts for legal action.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('AR_ACCOUNTANT', 'ar:penalty:assess'), ('AR_ACCOUNTANT', 'ar:fee:request'), ('AR_ACCOUNTANT', 'ar:letter:generate'),
    ('AR_ACCOUNTANT', 'ar:collection:manage'), ('AR_ACCOUNTANT', 'ar:employee:manage'),
    ('AR_SUPERVISOR', 'ar:fee:approve'), ('AR_SUPERVISOR', 'ar:letter:release'), ('AR_SUPERVISOR', 'ar:collection:legal'),
    ('AR_SUPERVISOR', 'ar:collection:manage'), ('AR_SUPERVISOR', 'ar:liquidation:approve'),
    ('CHIEF_ACCOUNTANT', 'ar:liquidation:approve'),
    ('LEGAL_COLLECTION_OFFICER', 'ar:collection:legal'), ('LEGAL_COLLECTION_OFFICER', 'ar:collection:manage'),
    ('LEGAL_COLLECTION_OFFICER', 'ar:agent:read'),
    ('REVENUE_ACCOUNTANT', 'rev:prize:upload')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AR_FEE', N'Fee charge to an agent', N'Approval of a fee charged under the approved penalty and fee rules (TOR 25.1.11)', 0),
    (NEWID(), 'AR_LETTER_RELEASE', N'Release of letters', N'Authorization to release a batch of dunning or demand letters (TOR 25.1.18)', 0),
    (NEWID(), 'AR_LIQUIDATION', N'Cash advance liquidation', N'Approval of a liquidation of a cash advance (TOR 25.4.1)', 0),
    (NEWID(), 'IMPORT_PRIZES', N'Prizes upload', N'Checker approval before prizes won are loaded (TOR 19.11)', 0),
    (NEWID(), 'IMPORT_PRIZE_CLAIMS', N'Prize claims upload', N'Checker approval before prize claims are loaded (TOR 19.11)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V3_4',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('AR_FEE', 'AR_LETTER_RELEASE', 'AR_LIQUIDATION', 'IMPORT_PRIZES', 'IMPORT_PRIZE_CLAIMS');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('AR_FEE', N'Supervisor approval', 'ar:fee:approve'),
             ('AR_LETTER_RELEASE', N'Release authorization', 'ar:letter:release'),
             ('AR_LIQUIDATION', N'Liquidation approval', 'ar:liquidation:approve'),
             ('IMPORT_PRIZES', N'Checker approval', 'rev:sales:approve'),
             ('IMPORT_PRIZE_CLAIMS', N'Checker approval', 'rev:sales:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO settings, not seeded (CL-070 to CL-073).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ar.penalty-rules', N'Penalties and fees on agents: JSON list of {code, name, kind (OVERDUE or MANUAL), graceDays, method (FIXED or PERCENT_OF_OPEN), amount, rate, rounding (HALF_UP or HALF_EVEN), fund, category}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ar.letter-templates', N'Dunning and demand letter templates: JSON list of {code, name, kind (DUNNING or DEMAND), debtorType (AGENT or EMPLOYEE), minDays, subject, body}; placeholders {debtorName} {debtorCode} {amountDue} {oldestDate} {daysOverdue} {asOf} {letterNo}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ap.budget-exempt-accounts', N'Accounts that vouchers may charge without a budget line (e.g. advances to officers and employees): JSON list of account codes',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('rev.prize-claim-days', N'Days after the draw within which a prize must be claimed before it is forfeited', 'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
