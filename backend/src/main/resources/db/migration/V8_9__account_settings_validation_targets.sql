-- Increment 68: accounts, required fields and validations (TOR 1.9-1.12; 2.1.9-2.1.12).
-- Settings whose values are account codes say so, so the configuration screen offers the account picker with the
-- account's name (TOR 1.10) and the server checks that every code exists and is active (TOR 1.9) when the value is
-- proposed and again at approval. account_fields lists the parts of the value that hold accounts, as
-- "<field>=<kind>" separated by ";" (an empty field is the whole value). Kinds: ACCOUNT (one active detail account),
-- ACCOUNTS (a list of active detail accounts), SUMMARY_ACCOUNTS (a list of active accounts, summary accounts covering
-- the accounts below them) and PREFIXES (a list of code prefixes, e.g. expense classes; not checked against the chart).
-- The user-defined validation rules (TOR 1.11, 1.12) need no table: each kind of record keeps its rules in the
-- approved setting validation.<kind>, defined when its first rules are proposed.
ALTER TABLE cfg.config_key ADD account_fields NVARCHAR(400) NULL;
GO

UPDATE cfg.config_key SET account_fields = N'=ACCOUNT' WHERE config_key = 'accounting.year-end-equity-account';
UPDATE cfg.config_key SET account_fields = N'=ACCOUNTS' WHERE config_key = 'ap.budget-exempt-accounts';
UPDATE cfg.config_key SET account_fields = N'=ACCOUNTS' WHERE config_key = 'acct.fx-revaluation-exclusions';
UPDATE cfg.config_key SET account_fields = N'=SUMMARY_ACCOUNTS' WHERE config_key = 'fr.cash-accounts';
UPDATE cfg.config_key SET account_fields = N'dueFromBranches=ACCOUNT;dueToHeadOffice=ACCOUNT' WHERE config_key = 'acct.reciprocal-accounts';
UPDATE cfg.config_key SET account_fields = N'excludedAccounts=ACCOUNTS' WHERE config_key = 'cash.petty-cash-rules';
UPDATE cfg.config_key SET account_fields = N'investing=PREFIXES;financing=PREFIXES' WHERE config_key = 'fr.pfrs18-categories';
UPDATE cfg.config_key SET account_fields = N'PS=PREFIXES;MOOE=PREFIXES;CO=PREFIXES' WHERE config_key = 'bud.expense-classes';
