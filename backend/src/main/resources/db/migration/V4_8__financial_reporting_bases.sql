-- Statements on a cash-flow basis (MP-5.6-06), and PCSO's list of cash accounts for them (not seeded).
ALTER TABLE rpt.statement DROP CONSTRAINT ck_statement_basis;
ALTER TABLE rpt.statement ADD CONSTRAINT ck_statement_basis CHECK (basis IN ('BALANCE', 'ACTIVITY', 'CASH_FLOW'));

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fr.cash-accounts', N'Cash and cash-equivalent accounts for the statement of cash flows: JSON list of account codes; each includes the accounts below it',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
