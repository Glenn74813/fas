-- Increment 130: the cash position rules PCSO has not decided, as approved, effective-dated settings with placeholders in
-- force until PCSO's values are approved (TOR 15.1, 15.2), and a default forecast scenario (TOR 15.16).

-- 1. Settings of the cash requirement report and the sources and application statement -----------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.cash-requirement.due-date-rule', N'Cash requirement report (TOR 15.1): how a voucher''s due date is worked out. JSON {"basis": "BILLING_RECEIVED_PLUS_TERMS" | "INVOICE_DATE_PLUS_TERMS" | "VOUCHER_DATE_PLUS_TERMS" | "VOUCHER_DATE_PLUS_FIXED_DAYS", "fixedDays": n (fixed basis only), "defaultTermsDays": n (suppliers without payment terms)}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.cash-requirement.buckets', N'Cash requirement report (TOR 15.1): the due buckets in order, in days from today (negative: overdue). JSON list of {"code", "label", "from", "to"}; the first has no from, the last no to, each starts the day after the one before',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.cash-requirement.include-obligations', N'Cash requirement report (TOR 15.1): true to count approved purchase orders not yet vouchered as cash required, in their own section and in the cumulative requirement',
     'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.fund-sources.cash-accounts', N'Sources and application of funds (TOR 15.2): the accounts counted as cash. JSON {"accounts": ["101"], "includeBankAccounts": true}; each code takes the accounts below it, and includeBankAccounts adds every bank account''s cash account',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 2. The default forecast scenario (TOR 15.16) ------------------------------------------------------------------------
-- The forecast opens on the approved default scenario in force on the day (latest default_from not after it); a scenario
-- marked placeholder is labelled so on screen until PCSO approves its own default scenario to replace it.
ALTER TABLE rpt.cash_forecast_scenario ADD
    is_placeholder BIT  NOT NULL CONSTRAINT df_cash_forecast_scenario_placeholder DEFAULT 0, -- 1: a placeholder set of assumptions, for PCSO to replace
    is_default     BIT  NOT NULL CONSTRAINT df_cash_forecast_scenario_default DEFAULT 0, -- 1: the forecast opens on it from default_from once approved
    default_from   DATE NULL; -- the day it becomes the default (a later approved default takes over from its own date)
GO
ALTER TABLE rpt.cash_forecast_scenario ADD CONSTRAINT ck_cash_forecast_scenario_default CHECK (is_default = 0 OR default_from IS NOT NULL);
GO
