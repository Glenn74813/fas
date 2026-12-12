-- Increment 77, cost allocation (TOR 1.15, 2.1.15): statistics as allocation bases (headcount, floor area, number of
-- transactions …) with figures per office and month, approved by a second person or uploaded through the import
-- pipeline; rules whose basis is a statistic, an account or account range, or several weighted criteria; a pool made
-- of several accounts and allocated whole, as a fixed amount or as a percentage; targets that are offices or units of a
-- reporting dimension (sector, department, region, branch …), in the pool's fund or another fund through the inter-fund
-- accounts; a step-down sequence; a monthly schedule that prepares runs for approval; and the reversal of a posted run.

-- Allocation statistics (the master): what is counted or measured per office, e.g. headcount in persons or floor area
-- in square metres. A statistic is proposed by one person and approved by another (ACCT_ALLOC_STAT).
CREATE TABLE acct.allocation_statistic (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_allocation_statistic PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_allocation_statistic_public UNIQUE,
    code            NVARCHAR(30)     NOT NULL,
    name            NVARCHAR(200)    NOT NULL,
    unit_label      NVARCHAR(50)     NOT NULL, -- what one unit of the figure is, e.g. persons, square metres, transactions
    description     NVARCHAR(500)    NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_astat_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'RETIRED')),
    prepared_by     BIGINT           NOT NULL,
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(500)    NULL
);
CREATE UNIQUE INDEX uq_astat_code ON acct.allocation_statistic (code) WHERE status IN ('PENDING', 'APPROVED');

-- A set of figures of one statistic for one month (entered on screen, or one statistic and month of an upload), approved
-- by someone other than the preparer (ACCT_ALLOC_STATVAL; an upload is approved through IMPORT_ALLOC_STATISTICS).
CREATE TABLE acct.allocation_stat_batch (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_allocation_stat_batch PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_allocation_stat_batch_public UNIQUE,
    statistic_id    BIGINT           NOT NULL CONSTRAINT fk_asb_statistic REFERENCES acct.allocation_statistic (id),
    period_month    DATE             NOT NULL CONSTRAINT ck_asb_month CHECK (DAY(period_month) = 1), -- the month the figures are for (its first day)
    source          NVARCHAR(10)     NOT NULL CONSTRAINT ck_asb_source CHECK (source IN ('ENTRY', 'UPLOAD')),
    import_job_id   UNIQUEIDENTIFIER NULL, -- the upload the figures came from
    note            NVARCHAR(500)    NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_asb_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    prepared_by     BIGINT           NOT NULL,
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(500)    NULL
);
CREATE INDEX ix_asb_statistic ON acct.allocation_stat_batch (statistic_id, period_month);

-- The figure of a statistic for one office and month. An approved figure applies from its month until a later month's
-- figure is approved; a newer approved figure for the same office and month supersedes the older one (kept).
CREATE TABLE acct.allocation_stat_value (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_allocation_stat_value PRIMARY KEY,
    batch_id     BIGINT          NOT NULL CONSTRAINT fk_asv_batch REFERENCES acct.allocation_stat_batch (id),
    statistic_id BIGINT          NOT NULL CONSTRAINT fk_asv_statistic REFERENCES acct.allocation_statistic (id),
    org_unit_id  BIGINT          NOT NULL CONSTRAINT fk_asv_unit REFERENCES org.org_unit (id),
    period_month DATE            NOT NULL,
    value        DECIMAL(19,4)   NOT NULL CONSTRAINT ck_asv_value CHECK (value >= 0),
    status       NVARCHAR(12)    NOT NULL CONSTRAINT ck_asv_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'SUPERSEDED'))
);
CREATE UNIQUE INDEX uq_asv_approved ON acct.allocation_stat_value (statistic_id, org_unit_id, period_month) WHERE status = 'APPROVED';
CREATE INDEX ix_asv_batch ON acct.allocation_stat_value (batch_id);

-- Rules: the new bases, the end of a criterion account range, the statistic, how a dimension target's share is spread
-- over its offices, the pool mode, the inter-fund accounts, the step-down sequence and the monthly schedule.
ALTER TABLE acct.allocation_rule DROP CONSTRAINT ck_ar_basis;
ALTER TABLE acct.allocation_rule ADD
    basis_account_to     NVARCHAR(50)  NULL,
    statistic_id         BIGINT        NULL CONSTRAINT fk_ar_statistic REFERENCES acct.allocation_statistic (id),
    spread_statistic_id  BIGINT        NULL CONSTRAINT fk_ar_spread_statistic REFERENCES acct.allocation_statistic (id),
    pool_mode            NVARCHAR(10)  NOT NULL CONSTRAINT df_ar_pool_mode DEFAULT 'BALANCE',
    pool_value           DECIMAL(19,4) NULL,
    interfund_receivable NVARCHAR(50)  NULL,
    interfund_payable    NVARCHAR(50)  NULL,
    sequence_no          INT           NULL,
    schedule             NVARCHAR(10)  NULL,
    schedule_from        DATE          NULL,
    next_period          DATE          NULL;
GO

ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_basis CHECK (basis IN ('RATIO', 'VARIABLE', 'CRITERIA', 'STATISTIC', 'WEIGHTED'));
ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_statistic CHECK ((basis = 'STATISTIC' AND statistic_id IS NOT NULL) OR (basis <> 'STATISTIC' AND statistic_id IS NULL));
ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_pool_mode CHECK ((pool_mode = 'BALANCE' AND pool_value IS NULL)
    OR (pool_mode = 'FIXED' AND pool_value > 0) OR (pool_mode = 'PERCENT' AND pool_value > 0 AND pool_value <= 100));
ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_interfund CHECK ((interfund_receivable IS NULL AND interfund_payable IS NULL)
    OR (interfund_receivable IS NOT NULL AND interfund_payable IS NOT NULL));
ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_sequence CHECK (sequence_no BETWEEN 1 AND 999);
ALTER TABLE acct.allocation_rule ADD CONSTRAINT ck_ar_schedule CHECK ((schedule IS NULL AND schedule_from IS NULL)
    OR (schedule = 'MONTHLY' AND schedule_from IS NOT NULL AND DAY(schedule_from) = 1 AND basis <> 'VARIABLE'));
CREATE INDEX ix_ar_schedule ON acct.allocation_rule (next_period) WHERE status = 'APPROVED' AND schedule IS NOT NULL;

-- The accounts that make up a rule's cost pool (all at the pool's office, in the rule's fund).
CREATE TABLE acct.allocation_pool_account (
    rule_id      BIGINT       NOT NULL CONSTRAINT fk_apa_rule REFERENCES acct.allocation_rule (id),
    line_no      INT          NOT NULL,
    account_code NVARCHAR(50) NOT NULL,
    CONSTRAINT pk_allocation_pool_account PRIMARY KEY (rule_id, line_no)
);
INSERT INTO acct.allocation_pool_account (rule_id, line_no, account_code) SELECT id, 1, source_account FROM acct.allocation_rule;

-- The criteria of a WEIGHTED rule: each a statistic or an account (or account range), with its weight in percent; the
-- weights add up to 100. A target's share is the weighted sum of its share of each criterion.
CREATE TABLE acct.allocation_criterion (
    rule_id      BIGINT        NOT NULL CONSTRAINT fk_acr_rule REFERENCES acct.allocation_rule (id),
    line_no      INT           NOT NULL,
    kind         NVARCHAR(10)  NOT NULL CONSTRAINT ck_acr_kind CHECK (kind IN ('STATISTIC', 'ACCOUNT')),
    statistic_id BIGINT        NULL CONSTRAINT fk_acr_statistic REFERENCES acct.allocation_statistic (id),
    account_from NVARCHAR(50)  NULL,
    account_to   NVARCHAR(50)  NULL,
    weight       DECIMAL(9,4)  NOT NULL CONSTRAINT ck_acr_weight CHECK (weight > 0 AND weight <= 100),
    CONSTRAINT pk_allocation_criterion PRIMARY KEY (rule_id, line_no),
    CONSTRAINT ck_acr_source CHECK ((kind = 'STATISTIC' AND statistic_id IS NOT NULL AND account_from IS NULL AND account_to IS NULL)
        OR (kind = 'ACCOUNT' AND statistic_id IS NULL AND account_from IS NOT NULL))
);

-- Targets: an office or a unit of a reporting dimension (whose offices share the target's amount), and the fund charged
-- when it is not the rule's own (the inter-fund accounts then balance each fund).
ALTER TABLE acct.allocation_target DROP CONSTRAINT fk_at_unit;
ALTER TABLE acct.allocation_target ALTER COLUMN org_unit_id BIGINT NULL;
ALTER TABLE acct.allocation_target ADD
    dimension_unit_id BIGINT       NULL CONSTRAINT fk_at_dimension_unit REFERENCES org.org_unit (id),
    fund_code         NVARCHAR(30) NULL CONSTRAINT fk_at_fund REFERENCES org.fund (code);
GO

ALTER TABLE acct.allocation_target ADD CONSTRAINT fk_at_unit FOREIGN KEY (org_unit_id) REFERENCES org.org_unit (id);
ALTER TABLE acct.allocation_target ADD CONSTRAINT ck_at_office_or_dimension CHECK ((org_unit_id IS NOT NULL AND dimension_unit_id IS NULL)
    OR (org_unit_id IS NULL AND dimension_unit_id IS NOT NULL));

-- Runs: REVERSED when the run's journal is reversed (the period is free for a new run); the step-down batch and step,
-- the pool balance it was computed from and the part carried in from earlier steps still waiting for approval, whether
-- the schedule prepared it, and the reversal request.
ALTER TABLE acct.allocation_run DROP CONSTRAINT ck_arun_status;
ALTER TABLE acct.allocation_run ADD
    batch_id              UNIQUEIDENTIFIER NULL,
    step_no               INT              NULL,
    pool_balance          DECIMAL(19,2)    NULL,
    carried_in            DECIMAL(19,2)    NULL,
    scheduled             BIT              NOT NULL CONSTRAINT df_arun_scheduled DEFAULT 0,
    reversal_reason       NVARCHAR(500)    NULL,
    reversal_date         DATE             NULL,
    reversal_requested_by BIGINT           NULL,
    reversal_requested_at DATETIME2(3)     NULL,
    reversal_journal_id   BIGINT           NULL CONSTRAINT fk_arun_reversal_journal REFERENCES acct.journal (id),
    reversed_at           DATETIME2(3)     NULL;
GO

ALTER TABLE acct.allocation_run ADD CONSTRAINT ck_arun_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'REVERSED'));
UPDATE acct.allocation_run SET pool_balance = pool_amount;
CREATE INDEX ix_arun_journal ON acct.allocation_run (journal_id);

-- Run lines: the rule's target each line comes from, the fund charged, the dimension unit it falls under, and how the
-- basis figure was made up (for weighted criteria and dimension shares).
ALTER TABLE acct.allocation_run_line ADD
    target_no         INT            NULL,
    fund_code         NVARCHAR(30)   NULL,
    dimension_unit_id BIGINT         NULL CONSTRAINT fk_arl_dimension_unit REFERENCES org.org_unit (id),
    basis_detail      NVARCHAR(400)  NULL;
GO

UPDATE l SET target_no = l.line_no, fund_code = r.fund_code
FROM acct.allocation_run_line l JOIN acct.allocation_run x ON x.id = l.run_id JOIN acct.allocation_rule r ON r.id = x.rule_id;

-- The pool accounts a run credits: each account's balance for the period (with amounts carried in from earlier steps)
-- and the part of the allocated amount credited to it.
CREATE TABLE acct.allocation_run_source (
    run_id       BIGINT        NOT NULL CONSTRAINT fk_ars_run REFERENCES acct.allocation_run (id),
    line_no      INT           NOT NULL,
    account_code NVARCHAR(50)  NOT NULL,
    balance      DECIMAL(19,2) NOT NULL,
    amount       DECIMAL(19,2) NOT NULL CONSTRAINT ck_ars_amount CHECK (amount >= 0),
    CONSTRAINT pk_allocation_run_source PRIMARY KEY (run_id, line_no)
);
INSERT INTO acct.allocation_run_source (run_id, line_no, account_code, balance, amount)
SELECT x.id, 1, r.source_account, x.pool_amount, x.pool_amount FROM acct.allocation_run x JOIN acct.allocation_rule r ON r.id = x.rule_id;

-- Step-down: what an earlier step of the same period, still waiting for approval, charged to this run's pool.
CREATE TABLE acct.allocation_run_carry (
    run_id      BIGINT        NOT NULL CONSTRAINT fk_arc_run REFERENCES acct.allocation_run (id),
    from_run_id BIGINT        NOT NULL CONSTRAINT fk_arc_from_run REFERENCES acct.allocation_run (id),
    amount      DECIMAL(19,2) NOT NULL,
    CONSTRAINT pk_allocation_run_carry PRIMARY KEY (run_id, from_run_id)
);

-- Statistics are seen by those who see allocations; maintained by the accountant and approved by the chief accountant.
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_ALLOC_STAT', N'Allocation statistic', N'New statistic used as a cost allocation basis (e.g. headcount, floor area)', 0),
    (NEWID(), 'ACCT_ALLOC_STATVAL', N'Allocation statistic figures', N'Figures of an allocation statistic per office for a month', 0),
    (NEWID(), 'ACCT_ALLOC_REVERSE', N'Cost allocation reversal', N'Reversal of a posted cost allocation run; frees the period for a new run', 0),
    (NEWID(), 'IMPORT_ALLOC_STATISTICS', N'Allocation statistics upload', N'Figures of allocation statistics per office and month, uploaded from a CSV or Excel file', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_7',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('ACCT_ALLOC_STAT', 'ACCT_ALLOC_STATVAL', 'ACCT_ALLOC_REVERSE', 'IMPORT_ALLOC_STATISTICS');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Accounting review', 'acct:alloc:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type IN ('ACCT_ALLOC_STAT', 'ACCT_ALLOC_STATVAL', 'ACCT_ALLOC_REVERSE', 'IMPORT_ALLOC_STATISTICS') AND v.version_no = 1;
