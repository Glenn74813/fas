-- Increment 131: TOR 15 loose ends in the check life cycle (15.5, 15.10).
--
-- 1. A voucher tagged paid by hand outside FAS (ADA, auto-debit, bank debit) is linked to its bank statement debit line
--    when the statement arrives: automatically when exactly one line fits by amount, date window and reference, else
--    confirmed by a person. How and by whom the line was linked is kept.
-- 2. A peso ADA, auto-debit or bank debit may pay a foreign-currency voucher: the foreign amount, the rate used (the
--    day's approved rate, or the bank's rate given on the request with its reason) and the realized exchange difference
--    posted on approval are kept.
-- 3. Settings: the default way a released check returned uncashed is handled (both ways stay available), and the date
--    window used to link hand-tagged payments to statement lines. Both are placeholders until PCSO approves its own.

ALTER TABLE chk.outside_payment ADD
    currency_code   NVARCHAR(3)    NULL,     -- the voucher's currency when it is payable in foreign currency; NULL = pesos
    foreign_amount  DECIMAL(19, 4) NULL,     -- the foreign amount settled (the voucher's net)
    fx_rate         DECIMAL(19, 8) NULL,     -- pesos per unit used (the day's approved rate, or the bank's rate)
    fx_rate_reason  NVARCHAR(500)  NULL,     -- set when the bank's rate was used instead of the approved rate
    realized_fx     DECIMAL(19, 4) NULL,     -- realized exchange gain (+) or loss (-) posted on approval
    line_linked_how NVARCHAR(10)   NULL,     -- REQUEST (picked when tagging), AUTO (on the statement's arrival), CONFIRMED (by a person)
    line_linked_by  BIGINT         NULL CONSTRAINT fk_op_linker REFERENCES iam.fas_user (id),
    line_linked_at  DATETIME2(3)   NULL;
GO

ALTER TABLE chk.outside_payment ADD
    CONSTRAINT ck_op_fx CHECK ((currency_code IS NULL AND foreign_amount IS NULL AND fx_rate IS NULL AND fx_rate_reason IS NULL)
                               OR (currency_code IS NOT NULL AND foreign_amount > 0 AND fx_rate > 0)),
    CONSTRAINT ck_op_linked_how CHECK (line_linked_how IS NULL OR line_linked_how IN ('REQUEST', 'AUTO', 'CONFIRMED')),
    CONSTRAINT ck_op_linked CHECK ((statement_line_id IS NULL AND line_linked_how IS NULL) OR (statement_line_id IS NOT NULL AND line_linked_how IS NOT NULL));
GO

-- payments already matched to a line when tagged (increment 110)
UPDATE chk.outside_payment SET line_linked_how = 'REQUEST', line_linked_by = requested_by, line_linked_at = requested_at
WHERE statement_line_id IS NOT NULL AND line_linked_how IS NULL;
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('checks.returned-uncashed-handling', N'Default way a released check returned uncashed is handled: VOID_AFTER_RELEASE (reversal that reopens the voucher) or LOST_STALE_REPLACE (lost or stale, then a replacement); the other way stays available (TOR 15.10)',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('checks.outside-payment-link-days', N'Days before or after the tagged payment date within which a bank statement debit is linked to a payment tagged paid by hand (TOR 15.5)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO
