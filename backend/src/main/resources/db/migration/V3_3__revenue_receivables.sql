-- Phase 3: accounts receivable from agents (TOR 25) and revenue allocation of sales (TOR 19, 20).
-- Allocation ratios, remittance rules and write-off limits are approved, effective-dated settings (G §7); none is seeded.

CREATE SCHEMA ar;
GO
CREATE SCHEMA rev;
GO

-- Agent's master file (TOR 25.2.1), uploaded from the systems provider / BOS (TOR 25.1.2) or kept one by one (TOR 25.1.14).
CREATE TABLE ar.agent (
    id                     BIGINT IDENTITY  NOT NULL CONSTRAINT pk_agent PRIMARY KEY,
    public_id              UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_agent_public UNIQUE,
    agency_code            NVARCHAR(30)     NOT NULL CONSTRAINT uq_agent_code UNIQUE,
    agency_name            NVARCHAR(300)    NOT NULL,
    branch_unit_id         BIGINT           NOT NULL CONSTRAINT fk_agent_branch REFERENCES org.org_unit (id),
    agent_type             NVARCHAR(30)     NOT NULL,
    bond_type              NVARCHAR(10)     NULL CONSTRAINT ck_agent_bond CHECK (bond_type IN ('CASH', 'SURETY')),
    bond_amount            DECIMAL(19,4)    NULL,
    bond_expiry            DATE             NULL,
    insurance_claims_amount DECIMAL(19,4)   NULL,
    agreement_expiry       DATE             NULL,
    address                NVARCHAR(500)    NULL,
    email                  NVARCHAR(200)    NULL,
    contact_no             NVARCHAR(50)     NULL,
    status                 NVARCHAR(10)     NOT NULL CONSTRAINT ck_agent_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at             DATETIME2(3)     NOT NULL,
    updated_at             DATETIME2(3)     NOT NULL,
    row_version            BIGINT           NOT NULL
);
CREATE INDEX ix_agent_branch ON ar.agent (branch_unit_id);

-- What an agent owes, one item per sales line and fund/category (TOR 19.12: AR-Operating, Charity, Prize, Printing Cost).
CREATE TABLE ar.receivable (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_receivable PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_receivable_public UNIQUE,
    agent_id      BIGINT           NOT NULL CONSTRAINT fk_rcv_agent REFERENCES ar.agent (id),
    source_type   NVARCHAR(30)     NOT NULL,
    source_ref    NVARCHAR(60)     NOT NULL,
    business_date DATE             NOT NULL,
    game_code     NVARCHAR(30)     NOT NULL,
    fund_code     NVARCHAR(30)     NOT NULL CONSTRAINT fk_rcv_fund REFERENCES org.fund (code),
    category      NVARCHAR(30)     NOT NULL,
    amount        DECIMAL(19,4)    NOT NULL CONSTRAINT ck_rcv_amount CHECK (amount > 0),
    open_amount   DECIMAL(19,4)    NOT NULL,
    status        NVARCHAR(12)     NOT NULL CONSTRAINT ck_rcv_status CHECK (status IN ('OPEN', 'PAID', 'WRITTEN_OFF')),
    created_at    DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL,
    CONSTRAINT ck_rcv_open CHECK (open_amount >= 0 AND open_amount <= amount),
    CONSTRAINT uq_rcv_source UNIQUE (source_type, source_ref, fund_code, category)
);
CREATE INDEX ix_rcv_agent_open ON ar.receivable (agent_id, status, business_date);

-- Remittances from the depository banks' e-payment / ONCOLL reports (TOR 25.1.3).
CREATE TABLE ar.remittance (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_remittance PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_remittance_public UNIQUE,
    import_job           NVARCHAR(40)     NOT NULL,
    bank_account_id      BIGINT           NOT NULL CONSTRAINT fk_rem_bank REFERENCES cash.bank_account (id),
    bank_ref             NVARCHAR(100)    NOT NULL,
    remittance_date      DATE             NOT NULL,
    reported_agency_code NVARCHAR(30)     NOT NULL,
    reported_agency_name NVARCHAR(300)    NULL,
    reported_branch_code NVARCHAR(30)     NULL,
    payment_mode         NVARCHAR(30)     NOT NULL,
    amount               DECIMAL(19,4)    NOT NULL CONSTRAINT ck_rem_amount CHECK (amount > 0),
    sales_date_to        DATE             NULL,      -- last sales date the remittance covers (e.g. the PWAR week)
    agent_id             BIGINT           NULL CONSTRAINT fk_rem_agent REFERENCES ar.agent (id),
    status               NVARCHAR(12)     NOT NULL CONSTRAINT ck_rem_status CHECK (status IN ('UNMATCHED', 'PENDING_RULE', 'HELD', 'APPLIED')),
    outcome              NVARCHAR(8)      NULL CONSTRAINT ck_rem_outcome CHECK (outcome IN ('EXACT', 'SHORT', 'EXCESS')),
    amount_due           DECIMAL(19,4)    NULL,      -- net amount due when the remittance was applied
    applied_amount       DECIMAL(19,4)    NULL,
    excess_amount        DECIMAL(19,4)    NULL,
    excess_fund          NVARCHAR(30)     NULL,
    rule_version         UNIQUEIDENTIFIER NULL,      -- the ar.remittance-allocation version used for a short or excess remittance
    exception_note       NVARCHAR(1000)   NULL,
    journal_id           UNIQUEIDENTIFIER NULL,
    applied_by           BIGINT           NULL,
    applied_at           DATETIME2(3)     NULL,
    created_at           DATETIME2(3)     NOT NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT uq_rem_bank_ref UNIQUE (bank_account_id, bank_ref)
);
CREATE INDEX ix_rem_status ON ar.remittance (status, remittance_date);
CREATE INDEX ix_rem_agent ON ar.remittance (agent_id, remittance_date);

-- How each remittance was distributed over the agent's receivables, hence over the funds (TOR 25.1.5).
CREATE TABLE ar.remittance_application (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_remittance_application PRIMARY KEY,
    remittance_id BIGINT          NOT NULL CONSTRAINT fk_ra_remittance REFERENCES ar.remittance (id),
    receivable_id BIGINT          NOT NULL CONSTRAINT fk_ra_receivable REFERENCES ar.receivable (id),
    fund_code     NVARCHAR(30)    NOT NULL,
    amount        DECIMAL(19,4)   NOT NULL CONSTRAINT ck_ra_amount CHECK (amount > 0)
);
CREATE INDEX ix_ra_remittance ON ar.remittance_application (remittance_id);

-- Transfers from a collecting account to a fund's own account, within what was allocated to that fund (TOR 25.1.7).
CREATE TABLE ar.remittance_transfer (
    id                    BIGINT IDENTITY  NOT NULL CONSTRAINT pk_remittance_transfer PRIMARY KEY,
    public_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_rt_public UNIQUE,
    collecting_account_id BIGINT           NOT NULL CONSTRAINT fk_rt_from REFERENCES cash.bank_account (id),
    fund_account_id       BIGINT           NOT NULL CONSTRAINT fk_rt_to REFERENCES cash.bank_account (id),
    fund_code             NVARCHAR(30)     NOT NULL,
    amount                DECIMAL(19,4)    NOT NULL CONSTRAINT ck_rt_amount CHECK (amount > 0),
    transfer_date         DATE             NOT NULL,
    reference             NVARCHAR(100)    NULL,
    status                NVARCHAR(10)     NOT NULL CONSTRAINT ck_rt_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'WITHDRAWN')),
    journal_id            UNIQUEIDENTIFIER NULL,
    requested_by          BIGINT           NOT NULL,
    requested_at          DATETIME2(3)     NOT NULL,
    decided_by            BIGINT           NULL,
    decided_at            DATETIME2(3)     NULL,
    row_version           BIGINT           NOT NULL
);

-- Write-off of an agent's small residual balance (TOR 25.1.20, 25.1.21).
CREATE TABLE ar.write_off (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_write_off PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wo_public UNIQUE,
    agent_id     BIGINT           NOT NULL CONSTRAINT fk_wo_agent REFERENCES ar.agent (id),
    amount       DECIMAL(19,4)    NOT NULL CONSTRAINT ck_wo_amount CHECK (amount > 0),
    threshold    DECIMAL(19,4)    NOT NULL,
    reason       NVARCHAR(1000)   NOT NULL,
    status       NVARCHAR(10)     NOT NULL CONSTRAINT ck_wo_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'WITHDRAWN')),
    journal_id   UNIQUEIDENTIFIER NULL,
    requested_by BIGINT           NOT NULL,
    requested_at DATETIME2(3)     NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL
);
GO

-- PCSO games (TOR 19.4, 19.8): new games are added here, with their allocation in rev.allocation-rules.
CREATE TABLE rev.game (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_game PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_game_public UNIQUE,
    code         NVARCHAR(30)     NOT NULL CONSTRAINT uq_game_code UNIQUE,
    name         NVARCHAR(200)    NOT NULL,
    product_line NVARCHAR(60)     NULL,
    active       BIT              NOT NULL,
    created_by   BIGINT           NOT NULL,
    created_at   DATETIME2(3)     NOT NULL,
    row_version  BIGINT           NOT NULL
);

-- Sales per agent, game and draw from the sales upload (TOR 25.1.1, 25.1.8): drawn sales, or advance sales for a later draw.
CREATE TABLE rev.sales_line (
    id                    BIGINT IDENTITY  NOT NULL CONSTRAINT pk_sales_line PRIMARY KEY,
    public_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_sales_line_public UNIQUE,
    import_job            NVARCHAR(40)     NOT NULL,
    business_date         DATE             NOT NULL,
    draw_date             DATE             NOT NULL,
    sales_type            NVARCHAR(8)      NOT NULL CONSTRAINT ck_sl_type CHECK (sales_type IN ('DRAWN', 'ADVANCE')),
    game_code             NVARCHAR(30)     NOT NULL,
    agent_id              BIGINT           NOT NULL CONSTRAINT fk_sales_agent REFERENCES ar.agent (id),
    branch_unit_id        BIGINT           NOT NULL CONSTRAINT fk_sales_branch REFERENCES org.org_unit (id),
    gross_sales           DECIMAL(19,4)    NOT NULL CONSTRAINT ck_sales_gross CHECK (gross_sales > 0),
    deductions            DECIMAL(19,4)    NOT NULL,
    net_due               DECIMAL(19,4)    NOT NULL,
    rule_version          UNIQUEIDENTIFIER NOT NULL,   -- the rev.allocation-rules version applied (TOR 19.10, 19.13)
    journal_id            UNIQUEIDENTIFIER NULL,
    recognized_journal_id UNIQUEIDENTIFIER NULL,       -- advance sales: revenue recognized once drawn
    recognized_on         DATE             NULL,
    created_at            DATETIME2(3)     NOT NULL,
    row_version           BIGINT           NOT NULL,
    CONSTRAINT ck_sales_net CHECK (deductions >= 0 AND net_due = gross_sales - deductions),
    CONSTRAINT ck_sales_draw CHECK (draw_date >= business_date),
    CONSTRAINT uq_sales_key UNIQUE (agent_id, game_code, business_date, draw_date)
);
CREATE INDEX ix_sales_date ON rev.sales_line (business_date, game_code);
CREATE INDEX ix_sales_advance ON rev.sales_line (sales_type, draw_date) WHERE recognized_journal_id IS NULL;

-- Each sales line split over the funds and their categories by the approved ratios (TOR 19.7, 19.9).
CREATE TABLE rev.allocation_line (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_allocation_line PRIMARY KEY,
    sales_line_id   BIGINT          NOT NULL CONSTRAINT fk_al_sales REFERENCES rev.sales_line (id),
    fund_code       NVARCHAR(30)    NOT NULL CONSTRAINT fk_al_fund REFERENCES org.fund (code),
    category        NVARCHAR(30)    NOT NULL,
    rate            DECIMAL(9,8)    NOT NULL,
    gross_share     DECIMAL(19,4)   NOT NULL,
    deduction_share DECIMAL(19,4)   NOT NULL,
    net_share       DECIMAL(19,4)   NOT NULL,
    CONSTRAINT ck_al_net CHECK (net_share = gross_share - deduction_share)
);
CREATE INDEX ix_al_sales ON rev.allocation_line (sales_line_id);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ar:agent:read', 'accountsreceivable', N'View agents, receivables, remittances and AR reports'),
    ('ar:agent:manage', 'accountsreceivable', N'Add and update agents; upload the agent master file'),
    ('ar:agent:approve', 'accountsreceivable', N'Approve agent master file uploads'),
    ('ar:remittance:upload', 'accountsreceivable', N'Upload remittance reports; match, apply or hold remittances'),
    ('ar:remittance:approve', 'accountsreceivable', N'Approve remittance report uploads'),
    ('ar:writeoff:request', 'accountsreceivable', N'Request write-off of an agent''s small residual balance'),
    ('ar:writeoff:approve', 'accountsreceivable', N'Approve write-offs'),
    ('ar:transfer:request', 'accountsreceivable', N'Request transfer of allocated collections to a fund''s account'),
    ('ar:transfer:approve', 'accountsreceivable', N'Approve transfers of allocated collections'),
    ('rev:game:manage', 'revenueallocation', N'Add and update games'),
    ('rev:sales:upload', 'revenueallocation', N'Upload sales; recognize drawn advance sales'),
    ('rev:sales:approve', 'revenueallocation', N'Approve sales uploads'),
    ('rev:report:read', 'revenueallocation', N'View games, sales and revenue allocation reports');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'REVENUE_ACCOUNTANT', N'Revenue Accountant', N'Uploads sales and keeps games; reviews the revenue allocation.', 1, 0),
    (NEWID(), 'AR_ACCOUNTANT', N'Accounts Receivable Accountant', N'Keeps agents; uploads and applies remittances; requests write-offs and transfers.', 1, 0),
    (NEWID(), 'AR_SUPERVISOR', N'Accounts Receivable Supervisor', N'Approves sales, agent and remittance uploads and write-offs.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('REVENUE_ACCOUNTANT', 'rev:game:manage'), ('REVENUE_ACCOUNTANT', 'rev:sales:upload'), ('REVENUE_ACCOUNTANT', 'rev:report:read'),
    ('REVENUE_ACCOUNTANT', 'ar:agent:read'), ('REVENUE_ACCOUNTANT', 'imp:job:upload'), ('REVENUE_ACCOUNTANT', 'acct:coa:read'),
    ('AR_ACCOUNTANT', 'ar:agent:read'), ('AR_ACCOUNTANT', 'ar:agent:manage'), ('AR_ACCOUNTANT', 'ar:remittance:upload'),
    ('AR_ACCOUNTANT', 'ar:writeoff:request'), ('AR_ACCOUNTANT', 'ar:transfer:request'), ('AR_ACCOUNTANT', 'rev:report:read'),
    ('AR_ACCOUNTANT', 'imp:job:upload'), ('AR_ACCOUNTANT', 'cash:bank:read'), ('AR_ACCOUNTANT', 'acct:coa:read'),
    ('AR_SUPERVISOR', 'ar:agent:read'), ('AR_SUPERVISOR', 'ar:agent:approve'), ('AR_SUPERVISOR', 'ar:remittance:approve'),
    ('AR_SUPERVISOR', 'ar:writeoff:approve'), ('AR_SUPERVISOR', 'rev:sales:approve'), ('AR_SUPERVISOR', 'rev:report:read'),
    ('TREASURER', 'ar:transfer:approve'), ('TREASURER', 'ar:agent:read'),
    ('CHIEF_ACCOUNTANT', 'ar:agent:read'), ('CHIEF_ACCOUNTANT', 'rev:report:read'),
    ('AUDITOR', 'ar:agent:read'), ('AUDITOR', 'rev:report:read')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END, x.d
FROM (VALUES ('AR_ACCOUNTANT', 'AR_SUPERVISOR', N'Accounts Receivable Accountant and Supervisor cannot be held by the same person'),
             ('REVENUE_ACCOUNTANT', 'AR_SUPERVISOR', N'Revenue Accountant and Accounts Receivable Supervisor cannot be held by the same person'))
     AS x (ra, rb, d)
JOIN iam.role a ON a.code = x.ra JOIN iam.role b ON b.code = x.rb;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IMPORT_SALES', N'Sales upload', N'Checker approval before sales are allocated and agents'' receivables recognized (TOR 25.1.1)', 0),
    (NEWID(), 'IMPORT_AGENT_MASTER', N'Agent master file upload', N'Checker approval before the agent master file is loaded (TOR 25.1.2)', 0),
    (NEWID(), 'IMPORT_REMITTANCE', N'Remittance report upload', N'Checker approval before remittances are loaded and applied (TOR 25.1.3)', 0),
    (NEWID(), 'AR_WRITE_OFF', N'AR write-off', N'Write-off of a small residual agent balance (TOR 25.1.20, 25.1.21)', 0),
    (NEWID(), 'AR_REMITTANCE_TRANSFER', N'Transfer of allocated collections', N'Transfer to a fund''s account within its allocation (TOR 25.1.7)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V3_3',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('IMPORT_SALES', 'IMPORT_AGENT_MASTER', 'IMPORT_REMITTANCE', 'AR_WRITE_OFF', 'AR_REMITTANCE_TRANSFER');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('IMPORT_SALES', N'Checker approval', 'rev:sales:approve'),
             ('IMPORT_AGENT_MASTER', N'Checker approval', 'ar:agent:approve'),
             ('IMPORT_REMITTANCE', N'Checker approval', 'ar:remittance:approve'),
             ('AR_WRITE_OFF', N'Supervisor approval', 'ar:writeoff:approve'),
             ('AR_REMITTANCE_TRANSFER', N'Treasurer approval', 'ar:transfer:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO settings, not seeded (CL-002, CL-067, CL-068).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('rev.allocation-rules', N'Revenue allocation per game: JSON list of {game, rounding (HALF_UP or HALF_EVEN), deductionsBorneBy (PRO_RATA or FUND/CATEGORY), shares[{fund, category, rate}]} with rates adding up to 1',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ar.remittance-allocation', N'Distribution of short and excess remittances: JSON {short (PRO_RATA, OLDEST_FIRST or FUND_PRIORITY), fundPriority[], excess (AGENT_CREDIT), excessFund}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ar.writeoff-threshold', N'Largest residual agent balance that may be written off as a rounding difference', 'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL);
