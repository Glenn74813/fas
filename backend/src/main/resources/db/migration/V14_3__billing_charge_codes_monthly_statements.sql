-- Increment 94, no gaps (2026-12-11): each penalty bill line keeps the charge it bills (PENALTY or the fee's code), so
-- penalties already billed are found by that code rather than by their wording; and statements of account are
-- e-mailed every month to the customers with a balance (setting bill.statement-email-monthly, placeholder in force).

ALTER TABLE bill.billing_line ADD charge_code NVARCHAR(30) NULL; -- on a penalty bill: PENALTY or the fee's code
GO
-- penalty bills raised before the column: their penalty lines by the wording the system wrote
UPDATE l SET charge_code = 'PENALTY'
FROM bill.billing_line l JOIN bill.billing_statement b ON b.id = l.bill_id
WHERE b.penalty_of_bill_id IS NOT NULL AND l.description LIKE N'Penalty on bill %';

-- statements sent by the monthly run have no sender
ALTER TABLE bill.statement_mail ALTER COLUMN sent_by BIGINT NULL;
ALTER TABLE bill.statement_mail ADD automatic BIT NOT NULL CONSTRAINT df_stmail_automatic DEFAULT 0;
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bill.statement-email-monthly', N'Statements of account e-mailed every month: JSON {"enabled": true, "dayOfMonth": 5, "delinquentOnly": false, "minBalance": 0.01}: on that day the statement of the previous month goes to every customer with an e-mail address and at least that balance',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
