-- Increment 70: foreign currency on subledger documents (TOR 1.14, 2.1.14; PAS 21). Bank accounts have a currency
-- (foreign-currency deposit accounts such as COA 10103020 Cash in Bank-Foreign Currency, Current Account); disbursement
-- vouchers, checks drawn on foreign-currency accounts, bills, customer payments and their applications keep the foreign
-- amount, the currency and the rate the peso book amount was computed with. The rate is the approved rate in effect on
-- the document date (acct.exchange_rate); a different rate is accepted only with a reason, which is kept. Settlement at
-- a rate other than the carrying rate posts the realized exchange difference through the posting rules (event
-- FX_REALIZED, roles GAIN and LOSS, subtype the currency). Rates can also be uploaded from the BSP reference-rate file
-- through the import pipeline (IMPORT_EXCHANGE_RATES), approved by someone other than the uploader.
-- A NULL currency on a document means pesos (PHP), so every existing row stays as it is.

ALTER TABLE cash.bank_account ADD currency_code NCHAR(3) NOT NULL
    CONSTRAINT df_ba_currency DEFAULT 'PHP' CONSTRAINT fk_ba_currency REFERENCES acct.currency (code);

ALTER TABLE ap.disbursement_voucher ADD
    currency_code  NCHAR(3)      NULL CONSTRAINT fk_dv_currency REFERENCES acct.currency (code),
    fx_rate        DECIMAL(19,8) NULL,
    fx_rate_date   DATE          NULL,
    fx_rate_reason NVARCHAR(500) NULL,
    fc_gross       DECIMAL(19,4) NULL,
    fc_net         DECIMAL(19,4) NULL;
ALTER TABLE ap.dv_billing ADD fc_amount DECIMAL(19,4) NULL;
ALTER TABLE ap.dv_line ADD fc_amount DECIMAL(19,4) NULL;
GO
ALTER TABLE ap.disbursement_voucher ADD CONSTRAINT ck_dv_fc CHECK (
    (currency_code IS NULL AND fx_rate IS NULL AND fc_gross IS NULL AND fc_net IS NULL)
    OR (currency_code <> 'PHP' AND fx_rate > 0 AND fx_rate_date IS NOT NULL AND fc_gross > 0));

ALTER TABLE chk.[check] ADD
    currency_code NCHAR(3)      NULL CONSTRAINT fk_check_currency REFERENCES acct.currency (code),
    fc_amount     DECIMAL(19,4) NULL,
    fx_rate       DECIMAL(19,8) NULL,
    fx_rate_reason NVARCHAR(500) NULL,
    realized_fx   DECIMAL(19,4) NULL;     -- realized exchange gain (+) or loss (-) posted with the check
GO
ALTER TABLE chk.[check] ADD CONSTRAINT ck_check_fc CHECK (
    (currency_code IS NULL AND fc_amount IS NULL AND fx_rate IS NULL)
    OR (currency_code <> 'PHP' AND fc_amount > 0 AND fx_rate > 0));

ALTER TABLE bill.billing_statement ADD
    currency_code  NCHAR(3)      NULL CONSTRAINT fk_bill_currency REFERENCES acct.currency (code),
    fx_rate        DECIMAL(19,8) NULL,
    fx_rate_date   DATE          NULL,
    fx_rate_reason NVARCHAR(500) NULL,
    fc_total       DECIMAL(19,4) NULL,
    fc_paid        DECIMAL(19,4) NULL;
ALTER TABLE bill.billing_line ADD
    fc_unit_price DECIMAL(19,4) NULL,
    fc_discount   DECIMAL(19,4) NULL,
    fc_total      DECIMAL(19,4) NULL;
GO
ALTER TABLE bill.billing_statement ADD CONSTRAINT ck_bill_fc CHECK (
    (currency_code IS NULL AND fx_rate IS NULL AND fc_total IS NULL AND fc_paid IS NULL)
    OR (currency_code <> 'PHP' AND fx_rate > 0 AND fx_rate_date IS NOT NULL AND fc_total > 0 AND fc_paid >= 0 AND fc_paid <= fc_total));

ALTER TABLE bill.payment ADD
    currency_code  NCHAR(3)      NULL CONSTRAINT fk_bpay_currency REFERENCES acct.currency (code),
    fc_amount      DECIMAL(19,4) NULL,
    fx_rate        DECIMAL(19,8) NULL,
    fx_rate_reason NVARCHAR(500) NULL,
    realized_fx    DECIMAL(19,4) NULL;     -- realized exchange gain (+) or loss (-) posted with the payment
ALTER TABLE bill.payment_application ADD fc_amount DECIMAL(19,4) NULL;
GO
ALTER TABLE bill.payment ADD CONSTRAINT ck_bpay_fc CHECK (
    (currency_code IS NULL AND fc_amount IS NULL AND fx_rate IS NULL)
    OR (currency_code <> 'PHP' AND fc_amount > 0 AND fx_rate > 0));

-- An uploaded rate names the upload it came from (the approval of the upload is the approval of its rates).
ALTER TABLE acct.exchange_rate ADD import_job_id UNIQUEIDENTIFIER NULL;
GO

-- BSP reference-rate upload: entered by the accountant, approved by the chief accountant (another person).
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IMPORT_EXCHANGE_RATES', N'Exchange rate upload', N'Reference rates (e.g. the BSP reference rates) uploaded from a CSV or Excel file', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'IMPORT_EXCHANGE_RATES';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Rate verification', 'acct:fx:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'IMPORT_EXCHANGE_RATES' AND v.version_no = 1;

-- Those who prepare foreign-currency documents see currencies and rates (the peso equivalent is shown as they type).
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'acct:fx:read' FROM iam.role r
WHERE r.code IN ('AP_CLERK', 'CHECK_PREPARER', 'TREASURY_OFFICER', 'TREASURER', 'BILLING_OFFICER', 'CASHIER')
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'acct:fx:read');
