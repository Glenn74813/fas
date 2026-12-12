-- Increment 63: the rest of PFRS conformity (TOR 1.1, 2.1.1) as working functions with demo settings until PCSO gives
-- its own: government grants (PAS 20), accrued leave (PAS 19), income tax current and deferred (PAS 12), and the
-- revenue recognition point of each revenue stream (PFRS 15; CL-002). Each valuation is prepared by one person and
-- posted when another approves it; the accounts come from posting rules PCSO approves (GRANT, LEAVE, INCOME_TAX).

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('rev.recognition-points', N'When each revenue stream is recognised (PFRS 15; CL-002): JSON list of {"stream": "...", "point": "ON_DRAW|ON_SALE|ON_INVOICE|ON_DELIVERY|ON_COLLECTION|OVER_TIME", "basis": "..."}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('tax.income-tax', N'Income tax (PAS 12; NIRC Sec. 27): JSON {"rate": 0.25, "mcitRate": 0.02, "basis": "the law or ruling that sets PCSO''s tax"}; the tax due is the higher of the regular rate on taxable income and the minimum corporate income tax on gross income',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);

-- Government grants and donations received with conditions, held as deferred income until the conditions are met (PAS 20 ¶12).
CREATE TABLE rpt.grant_award (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_grant_award PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_grant_public UNIQUE,
    grantor          NVARCHAR(200)    NOT NULL,
    purpose          NVARCHAR(1000)   NOT NULL,
    conditions       NVARCHAR(2000)   NOT NULL,
    amount           DECIMAL(19,2)    NOT NULL CONSTRAINT ck_grant_amount CHECK (amount > 0),
    received_on      DATE             NOT NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_grant_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_grant_unit REFERENCES org.org_unit (id),
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_grant_status CHECK (status IN ('PENDING', 'APPROVED')),
    journal_id       UNIQUEIDENTIFIER NULL,          -- the receipt: Dr GRANT/RECEIPT, Cr GRANT/DEFERRED
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_grant_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_grant_approver REFERENCES iam.fas_user (id),
    CONSTRAINT ck_grant_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);

-- Part of a grant taken to income as its conditions are met: Dr GRANT/DEFERRED, Cr GRANT/INCOME.
CREATE TABLE rpt.grant_recognition (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_grant_recognition PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_grant_rec_public UNIQUE,
    grant_id         BIGINT           NOT NULL CONSTRAINT fk_grant_rec_grant REFERENCES rpt.grant_award (id),
    recognised_on    DATE             NOT NULL,
    amount           DECIMAL(19,2)    NOT NULL CONSTRAINT ck_grant_rec_amount CHECK (amount > 0),
    basis            NVARCHAR(1000)   NOT NULL,      -- which condition was met, and the evidence
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_grant_rec_status CHECK (status IN ('PENDING', 'APPROVED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_grant_rec_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_grant_rec_approver REFERENCES iam.fas_user (id),
    CONSTRAINT ck_grant_rec_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);

-- Employees' unused vacation and sick leave credits as the HRIS gives them on a date, valued as terminal leave would be
-- paid: credits x monthly salary x 0.0481927 (the CSC constant factor; CSC MC 41 s. 1998, Rule XVI) (PAS 19 ¶13-16).
CREATE TABLE rpt.leave_balance (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_leave_balance PRIMARY KEY,
    as_of            DATE             NOT NULL,
    employee_id      BIGINT           NOT NULL CONSTRAINT fk_leave_employee REFERENCES ar.employee (id),
    vacation_days    DECIMAL(9,3)     NOT NULL CONSTRAINT ck_leave_vl CHECK (vacation_days >= 0),
    sick_days        DECIMAL(9,3)     NOT NULL CONSTRAINT ck_leave_sl CHECK (sick_days >= 0),
    monthly_salary   DECIMAL(19,2)    NOT NULL CONSTRAINT ck_leave_salary CHECK (monthly_salary >= 0),
    daily_rate       DECIMAL(19,2)    NOT NULL CONSTRAINT ck_leave_rate CHECK (daily_rate >= 0),  -- monthly salary x 0.0481927, the CSC constant factor
    source           NVARCHAR(200)    NOT NULL,
    loaded_by        BIGINT           NOT NULL CONSTRAINT fk_leave_loader REFERENCES iam.fas_user (id),
    loaded_at        DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_leave_balance UNIQUE (as_of, employee_id)
);

-- The accrued leave liability brought to what the balances require: Dr LEAVE/EXPENSE, Cr LEAVE/LIABILITY (or the reverse).
CREATE TABLE rpt.leave_accrual (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_leave_accrual PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_leave_accrual_public UNIQUE,
    as_of            DATE             NOT NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_leave_accrual_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_leave_accrual_unit REFERENCES org.org_unit (id),
    employees        INT              NOT NULL,
    required         DECIMAL(19,2)    NOT NULL,
    current_liability DECIMAL(19,2)   NOT NULL,
    adjustment       DECIMAL(19,2)    NOT NULL,
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_leave_accrual_status CHECK (status IN ('PENDING', 'APPROVED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_leave_accrual_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_leave_accrual_approver REFERENCES iam.fas_user (id),
    CONSTRAINT ck_leave_accrual_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);

-- Income tax of a fiscal year and fund: current tax on taxable income, deferred tax on temporary differences (PAS 12).
CREATE TABLE rpt.income_tax (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_income_tax PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_income_tax_public UNIQUE,
    year_no          INT              NOT NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_income_tax_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_income_tax_unit REFERENCES org.org_unit (id),
    accounting_income DECIMAL(19,2)   NOT NULL,      -- income before income tax, from the statement of comprehensive income
    gross_income     DECIMAL(19,2)    NOT NULL,      -- total income, the base of the minimum corporate income tax
    taxable_income   DECIMAL(19,2)    NOT NULL,
    rate             DECIMAL(9,6)     NOT NULL,
    mcit_rate        DECIMAL(9,6)     NOT NULL,
    regular_tax      DECIMAL(19,2)    NOT NULL,
    minimum_tax      DECIMAL(19,2)    NOT NULL,
    current_tax      DECIMAL(19,2)    NOT NULL,
    asset_recoverable BIT             NOT NULL,      -- future taxable profit is probable, so a deferred tax asset may be recognised (PAS 12 ¶24, ¶34)
    deferred_unrecognised DECIMAL(19,2) NOT NULL,    -- deferred tax asset left unrecognised because recovery is not probable (PAS 12 ¶81(e))
    deferred_required DECIMAL(19,2)   NOT NULL,      -- net deferred tax the temporary differences require (asset positive)
    deferred_current DECIMAL(19,2)    NOT NULL,      -- net deferred tax already in the ledger
    deferred_adjustment DECIMAL(19,2) NOT NULL,
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_income_tax_status CHECK (status IN ('PENDING', 'APPROVED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_income_tax_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_income_tax_approver REFERENCES iam.fas_user (id),
    CONSTRAINT ck_income_tax_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);

-- The reconciling items from accounting income to taxable income.
CREATE TABLE rpt.income_tax_item (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_income_tax_item PRIMARY KEY,
    income_tax_id    BIGINT           NOT NULL CONSTRAINT fk_tax_item_tax REFERENCES rpt.income_tax (id),
    line_no          INT              NOT NULL,
    description      NVARCHAR(300)    NOT NULL,
    kind             NVARCHAR(10)     NOT NULL CONSTRAINT ck_tax_item_kind CHECK (kind IN ('PERMANENT', 'TEMPORARY')),
    amount           DECIMAL(19,2)    NOT NULL,      -- added to accounting income (negative deducts)
    closing_difference DECIMAL(19,2)  NULL,          -- temporary: the difference at year end; positive is deductible later
    CONSTRAINT uq_tax_item UNIQUE (income_tax_id, line_no)
);
