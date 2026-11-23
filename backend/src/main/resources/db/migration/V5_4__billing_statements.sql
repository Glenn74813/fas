-- Billing (TOR 16.1-16.5): internal customers and customers with several accounts, recurring bills, late-payment
-- penalties, corrected bills that replace cancelled ones, and a longer narrative on a bill.

-- An internal customer is a PCSO office; an account under a parent customer is consolidated with it (TOR 16.1, 16.3).
ALTER TABLE bill.customer DROP CONSTRAINT ck_bcust_type;
ALTER TABLE bill.customer ADD CONSTRAINT ck_bcust_type CHECK (customer_type IN ('INDIVIDUAL', 'CORPORATION', 'GOVERNMENT', 'INTERNAL'));
ALTER TABLE bill.customer ADD org_unit_id BIGINT NULL CONSTRAINT fk_bcust_unit REFERENCES org.org_unit (id),
    parent_id BIGINT NULL CONSTRAINT fk_bcust_parent REFERENCES bill.customer (id);
GO
ALTER TABLE bill.customer ADD CONSTRAINT ck_bcust_internal CHECK (customer_type <> 'INTERNAL' OR org_unit_id IS NOT NULL);
ALTER TABLE bill.customer ADD CONSTRAINT ck_bcust_parent CHECK (parent_id IS NULL OR parent_id <> id);

-- TOR 16.4, 16.5: a correction replaces a cancelled bill; the narrative describes the services at length.
ALTER TABLE bill.billing_statement ADD narrative NVARCHAR(4000) NULL,
    replaces_bill_id BIGINT NULL CONSTRAINT fk_bill_replaces REFERENCES bill.billing_statement (id),
    penalty_of_bill_id BIGINT NULL CONSTRAINT fk_bill_penalty_of REFERENCES bill.billing_statement (id),
    recurring_id BIGINT NULL;
GO

-- Recurring billing (TOR 16.1): a bill raised every period from the schedule's lines.
CREATE TABLE bill.recurring_bill (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_recurring_bill PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_rbill_public UNIQUE,
    customer_id    BIGINT           NOT NULL CONSTRAINT fk_rbill_customer REFERENCES bill.customer (id),
    fund_code      NVARCHAR(30)     NOT NULL CONSTRAINT fk_rbill_fund REFERENCES org.fund (code),
    org_unit_id    BIGINT           NOT NULL CONSTRAINT fk_rbill_unit REFERENCES org.org_unit (id),
    particulars    NVARCHAR(1000)   NOT NULL,
    narrative      NVARCHAR(4000)   NULL,
    lines_json     NVARCHAR(MAX)    NOT NULL,
    frequency      NVARCHAR(12)     NOT NULL CONSTRAINT ck_rbill_freq CHECK (frequency IN ('MONTHLY', 'QUARTERLY', 'SEMI_ANNUAL', 'ANNUAL')),
    next_bill_date DATE             NOT NULL,
    end_date       DATE             NULL,
    due_days       INT              NOT NULL CONSTRAINT ck_rbill_due CHECK (due_days BETWEEN 0 AND 365),
    auto_finalize  BIT              NOT NULL,
    status         NVARCHAR(8)      NOT NULL CONSTRAINT ck_rbill_status CHECK (status IN ('ACTIVE', 'PAUSED', 'ENDED')),
    bills_raised   INT              NOT NULL,
    owner_id       BIGINT           NOT NULL CONSTRAINT fk_rbill_owner REFERENCES iam.fas_user (id),
    created_at     DATETIME2(3)     NOT NULL,
    row_version    BIGINT           NOT NULL
);
CREATE INDEX ix_rbill_due ON bill.recurring_bill (status, next_bill_date);
CREATE UNIQUE INDEX uq_bill_recurring_date ON bill.billing_statement (recurring_id, bill_date) WHERE recurring_id IS NOT NULL AND status <> 'CANCELLED';
GO

-- PCSO's late-payment penalty (not seeded, CL-090).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bill.late-payment-penalty', N'Penalty on overdue bills: JSON {"ratePerMonth" (fraction of the unpaid principal per month or part), "graceDays", "revenueCode" (with a BILLING/REVENUE rule)}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
