-- Increment 85: cash management, general requirements (TOR 10.1).
-- 1. TOR 10.1.14(6): why an unreleased check was taken back. A check is SPOILED (the form was misprinted, torn or
--    filled in wrongly and its number is voided), RETURNED (returned unreleased: by a signatory for correction, or
--    refused by the payee) or CANCELLED (any other reason). The kind is given with the cancellation request and the
--    cancellation is approved as before (CHK_CANCEL). Checks already cancelled are CANCELLED.
-- 2. TOR 10.1.14(10), (11): the target time for a check, from the approval of its voucher (when the cash division
--    receives it) to its release, in hours. Without an approved value the time monitoring shows no target.
-- 3. Indexes for the reports run over any period: checks by preparation and release time, and the status history
--    of each check by time (status as at a date).

-- 1. Kind of cancellation ------------------------------------------------------------------------------------------
ALTER TABLE chk.[check] ADD cancel_kind NVARCHAR(10) NULL
    CONSTRAINT ck_check_cancel_kind CHECK (cancel_kind IS NULL OR cancel_kind IN ('SPOILED', 'RETURNED', 'CANCELLED'));
GO

UPDATE chk.[check] SET cancel_kind = 'CANCELLED' WHERE status IN ('CANCEL_PENDING', 'CANCELLED') AND cancel_kind IS NULL;
GO

-- 2. Target time for a check -----------------------------------------------------------------------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.preparation-sla-hours', N'Target time for a check, in hours from the approval of its voucher to the check''s release (time monitoring of check preparation, TOR 10.1.14(10))',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 3. Report indexes ------------------------------------------------------------------------------------------------
CREATE INDEX ix_check_prepared_at ON chk.[check] (prepared_at) INCLUDE (bank_account_id, dv_id, status, amount);
CREATE INDEX ix_check_released_at ON chk.[check] (released_at) INCLUDE (bank_account_id, dv_id, status, amount);
CREATE INDEX ix_check_history_check ON chk.check_status_history (check_id, changed_at) INCLUDE (to_status, changed_by);
GO
