-- Increment 132: no funds refusal without its audit entry (TOR 15.13).
--
-- Every refusal for insufficient funds is kept in chk.funds_refusal in a transaction of its own, and its audit entry is
-- written in another one (after the refused attempt's transaction when that one holds the audit chain). If the server
-- stops between the two, the refusal had no audit entry. audited_at records when the entry was written; a sweep job
-- (at startup and every few minutes) writes the entry of every refusal that has none, marked as written late.

ALTER TABLE chk.funds_refusal ADD
    audited_at  DATETIME2(3) NULL, -- when its audit entry (CHECK_REFUSED_INSUFFICIENT_FUNDS) was written; NULL = not yet
    audit_late  BIT          NOT NULL CONSTRAINT df_chk_fr_audit_late DEFAULT 0; -- 1 = written by the sweep after the refusal
GO

-- Refusals already audited (the entry names the refusal's id) are marked; the others are left for the sweep.
UPDATE r SET audited_at = r.occurred_at
FROM chk.funds_refusal r
WHERE EXISTS (SELECT 1 FROM aud.audit_event e
              WHERE e.action = 'CHECK_REFUSED_INSUFFICIENT_FUNDS'
                AND e.after_json LIKE '%' + LOWER(CONVERT(NVARCHAR(36), r.public_id)) + '%');
GO

CREATE INDEX ix_chk_fr_unaudited ON chk.funds_refusal (occurred_at) WHERE audited_at IS NULL;
GO

-- TOR 15.19: the bank's routing number (BRSTN) printed in the MICR line of checks on blank stock, per bank account.
-- Placeholder until each bank confirms it: with no value, the placeholder check layout prints 000000000, labelled.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.micr-brstn', N'MICR line of checks printed on blank stock (TOR 15.19): the BRSTN (bank routing number, 9 digits) of each bank account, as JSON {"bank account code": "BRSTN"}; an account not listed prints the placeholder 000000000',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO
