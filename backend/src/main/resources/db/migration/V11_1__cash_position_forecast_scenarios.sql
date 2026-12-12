-- Increment 91: cash position, sources and application of funds, and the multi-year cash-flow forecast (TOR 15.1-15.4,
-- 15.6, 15.16). The cash balance report, the cash requirement and the consolidation of checks per fund read the posted
-- records and need no table; the forecast keeps PCSO's approved assumptions (scenarios) and the forecasts saved as
-- baselines, so later actual receipts and payments can be set against them.

-- 15.16: a forecast scenario: a named set of assumptions for future years (recurring receipts and payments per fund,
-- with their yearly growth) and how the open documents are expected to be settled. Prepared by one person and approved
-- by another before it is used; an approved scenario is never changed (a new one is prepared instead).
CREATE TABLE rpt.cash_forecast_scenario (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cash_forecast_scenario PRIMARY KEY,
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cash_forecast_scenario_public UNIQUE,
    name                NVARCHAR(120)    NOT NULL, -- e.g. "Base case 2027-2029"
    kind                NVARCHAR(12)     NOT NULL CONSTRAINT ck_cash_forecast_scenario_kind CHECK (kind IN ('BASE', 'OPTIMISTIC', 'PESSIMISTIC', 'OTHER')), -- the case it stands for
    description         NVARCHAR(1000)   NULL, -- the basis of the assumptions (approved budget, sales projections …)
    receipts_pct        DECIMAL(9,4)     NOT NULL CONSTRAINT df_cash_forecast_scenario_rpct DEFAULT 100
                         CONSTRAINT ck_cash_forecast_scenario_rpct CHECK (receipts_pct BETWEEN 0 AND 200), -- share of open receipts (bills, orders of payment, receivables) expected to be collected
    receipt_delay_days  INT              NOT NULL CONSTRAINT df_cash_forecast_scenario_rdelay DEFAULT 0
                         CONSTRAINT ck_cash_forecast_scenario_rdelay CHECK (receipt_delay_days BETWEEN 0 AND 365), -- days open receipts are expected to come in after their due date
    payment_delay_days  INT              NOT NULL CONSTRAINT df_cash_forecast_scenario_pdelay DEFAULT 0
                         CONSTRAINT ck_cash_forecast_scenario_pdelay CHECK (payment_delay_days BETWEEN 0 AND 365), -- days approved vouchers are expected to be paid after they fall due
    status              NVARCHAR(18)     NOT NULL CONSTRAINT ck_cash_forecast_scenario_status CHECK (status IN
                         ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'RETIRED')), -- only APPROVED is used by the forecast
    prepared_by         BIGINT           NOT NULL CONSTRAINT fk_cash_forecast_scenario_preparer REFERENCES iam.fas_user (id), -- who prepared it
    prepared_at         DATETIME2(3)     NOT NULL, -- when it was prepared or last changed
    submitted_at        DATETIME2(3)     NULL, -- when it was submitted for approval
    decided_by          BIGINT           NULL CONSTRAINT fk_cash_forecast_scenario_decider REFERENCES iam.fas_user (id), -- who approved, rejected or retired it
    decided_at          DATETIME2(3)     NULL, -- when it was decided
    decision_reason     NVARCHAR(1000)   NULL, -- the approver's remarks
    row_version         BIGINT           NOT NULL, -- optimistic locking
    CONSTRAINT ck_cash_forecast_scenario_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX ux_cash_forecast_scenario_name ON rpt.cash_forecast_scenario (name) WHERE status <> 'REJECTED' AND status <> 'RETIRED';
GO

-- 15.16: one assumption of a scenario: a recurring receipt or payment of a fund, a yearly amount for the first year it
-- applies, growing (or falling) by a rate each later year, spread evenly over the months of the years it covers.
CREATE TABLE rpt.cash_forecast_assumption (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_cash_forecast_assumption PRIMARY KEY,
    scenario_id    BIGINT          NOT NULL CONSTRAINT fk_cash_forecast_assumption_scenario REFERENCES rpt.cash_forecast_scenario (id), -- the scenario
    line_no        INT             NOT NULL, -- order on the scenario
    fund_code      NVARCHAR(30)    NOT NULL CONSTRAINT fk_cash_forecast_assumption_fund REFERENCES org.fund (code), -- the fund it applies to
    direction      NVARCHAR(3)     NOT NULL CONSTRAINT ck_cash_forecast_assumption_dir CHECK (direction IN ('IN', 'OUT')), -- receipt or payment
    category       NVARCHAR(120)   NOT NULL, -- what it is, e.g. "Lotto sales share", "Prize payments", "Salaries"
    basis          NVARCHAR(500)   NULL, -- where the figure comes from
    annual_amount  DECIMAL(19,4)   NOT NULL CONSTRAINT ck_cash_forecast_assumption_amount CHECK (annual_amount >= 0), -- pesos a year in from_year
    growth_pct     DECIMAL(9,4)    NOT NULL CONSTRAINT df_cash_forecast_assumption_growth DEFAULT 0
                    CONSTRAINT ck_cash_forecast_assumption_growth CHECK (growth_pct BETWEEN -100 AND 1000), -- yearly change after from_year, percent
    from_year      INT             NOT NULL, -- first calendar year it applies
    to_year        INT             NOT NULL, -- last calendar year it applies
    CONSTRAINT uq_cash_forecast_assumption UNIQUE (scenario_id, line_no),
    CONSTRAINT ck_cash_forecast_assumption_years CHECK (from_year BETWEEN 2000 AND 2200 AND to_year >= from_year AND to_year - from_year < 10)
);
GO

-- 15.16: a forecast saved as a baseline (what was expected, period by period and fund by fund, on the day it was run),
-- so the actual receipts and payments posted later can be compared with it.
CREATE TABLE rpt.cash_forecast_baseline (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cash_forecast_baseline PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cash_forecast_baseline_public UNIQUE,
    name         NVARCHAR(120)    NOT NULL, -- e.g. "Forecast for 2027, as of December 2026"
    scenario_id  BIGINT           NULL CONSTRAINT fk_cash_forecast_baseline_scenario REFERENCES rpt.cash_forecast_scenario (id), -- the scenario used; NULL = open documents only
    fund_code    NVARCHAR(30)     NULL CONSTRAINT fk_cash_forecast_baseline_fund REFERENCES org.fund (code), -- NULL = every fund
    granularity  NVARCHAR(8)      NOT NULL CONSTRAINT ck_cash_forecast_baseline_gran CHECK (granularity IN ('MONTH', 'QUARTER', 'YEAR')), -- period length
    as_of        DATE             NOT NULL, -- the day the forecast was run (its opening cash)
    saved_by     BIGINT           NOT NULL CONSTRAINT fk_cash_forecast_baseline_user REFERENCES iam.fas_user (id), -- who saved it
    saved_at     DATETIME2(3)     NOT NULL -- when it was saved
);
GO

-- 15.16: the figures of one period and fund of a saved baseline.
CREATE TABLE rpt.cash_forecast_baseline_period (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_cash_forecast_baseline_period PRIMARY KEY,
    baseline_id  BIGINT          NOT NULL CONSTRAINT fk_cash_forecast_baseline_period_baseline REFERENCES rpt.cash_forecast_baseline (id), -- the baseline
    fund_code    NVARCHAR(30)    NOT NULL CONSTRAINT fk_cash_forecast_baseline_period_fund REFERENCES org.fund (code), -- the fund
    period_no    INT             NOT NULL, -- 1 = the first period
    period_from  DATE            NOT NULL, -- first day of the period
    period_to    DATE            NOT NULL, -- last day of the period
    opening      DECIMAL(19,4)   NOT NULL, -- cash expected at the start
    receipts     DECIMAL(19,4)   NOT NULL, -- receipts expected in the period
    payments     DECIMAL(19,4)   NOT NULL, -- payments expected in the period
    closing      DECIMAL(19,4)   NOT NULL, -- cash expected at the end
    CONSTRAINT uq_cash_forecast_baseline_period UNIQUE (baseline_id, fund_code, period_no)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('rpt:forecast:prepare', 'financialreporting', N'Prepare cash-flow forecast scenarios (assumptions) and save forecasts as baselines'),
    ('rpt:forecast:approve', 'financialreporting', N'Approve, reject or retire cash-flow forecast scenarios prepared by others');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r CROSS JOIN (VALUES ('rpt:forecast:prepare')) p (code)
WHERE r.code IN ('TREASURY_OFFICER', 'ACCOUNTANT')
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = p.code);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r CROSS JOIN (VALUES ('rpt:forecast:approve')) p (code)
WHERE r.code IN ('TREASURER', 'CHIEF_ACCOUNTANT', 'CONTROLLER')
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = p.code);

-- The treasury officer prepares the forecast, so may also read it (the cash-flow forecast needs rpt:accomplishment:read).
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'rpt:accomplishment:read' FROM iam.role r
WHERE r.code = 'TREASURY_OFFICER'
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'rpt:accomplishment:read');
GO
