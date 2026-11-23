-- Increment 56: data for COA's computer-assisted audit and the reconciliation of subsidiary ledgers (items 18 and 19
-- of the COA references review).

-- Published read view of users' names (D §1), so the ledger and cash exports can say who prepared and approved each
-- record without joining the identity tables.
CREATE VIEW iam.v_user AS
SELECT u.id, u.display_name FROM iam.fas_user u;
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('rpt.export-row-limit', N'The most rows an ad hoc report exports to CSV (default 50,000; up to 1,000,000), e.g. raised for the COA audit team''s data extraction',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
