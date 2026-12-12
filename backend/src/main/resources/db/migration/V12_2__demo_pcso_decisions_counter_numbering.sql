-- Increment 102: the decisions PCSO had not yet given, built as approved demo settings it may replace (CL-011, CL-017,
-- CL-021, CL-022, CL-054, CL-057, CL-083).
-- 1. Number series that restart every month (JEV numbers per fund and journal, e.g. JEV-CF-GJ-2026-12-0001).
-- 2. Which series numbers the journals (accounting.jev-numbering) and the receipts of an office (cash.receipt-numbering:
--    per cashier, as with the accountable forms each cashier is issued).
-- 3. Card and bank-transfer payments at the counter, beside cash and checks: the card's brand, last four digits only
--    (never the full number), terminal and approval code; the transfer's bank, reference, date and the PCSO account it
--    credited; card payments settled by the acquiring bank into a PCSO account, net of its fee.
-- 4. Whether the target time for a check counts office hours (checks.preparation-sla-basis).

-- 1. Monthly reset ---------------------------------------------------------------------------------------------------
ALTER TABLE cfg.number_series DROP CONSTRAINT ck_ns_reset;
GO
ALTER TABLE cfg.number_series ADD CONSTRAINT ck_ns_reset CHECK (reset_policy IN ('NEVER', 'YEARLY', 'MONTHLY'));
GO

-- 2. Which series is used --------------------------------------------------------------------------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('accounting.jev-numbering', N'Journal entry voucher numbers: JSON {"series": "JEV_FUND_BOOK", "fundPrefixes": {"CHARITY": "CF"}, "multiFundPrefix": "MF", "bookCodes": {"GENERAL": "GJ"}, "basis": "..."}; without a value the series JEV is used',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('cash.receipt-numbering', N'Receipt numbers of a collecting office: JSON {"series": "AR_CASHIER", "cashierCodes": {"sign-in name": "C01"}, "basis": "..."}; without a value the series CASH_RECEIPT is used',
     'JSON', 'ORG_UNIT', SYSUTCDATETIME(), NULL),
    ('checks.preparation-sla-basis', N'How the target time for a check is counted: WORKING_HOURS (office hours on working days, the workflow calendar) or ELAPSED_HOURS (every hour); without a value, elapsed hours',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 3. Card and bank-transfer payments ---------------------------------------------------------------------------------
-- A batch of card payments the acquiring bank credited to a PCSO account (its settlement report): the gross of the
-- card payments, less the bank's merchant discount fee, is the net credited.
CREATE TABLE cash.card_settlement (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_card_settlement PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_card_settlement_public UNIQUE, -- the settlement's ID in the API
    bank_account_id BIGINT           NOT NULL CONSTRAINT fk_card_settlement_bank REFERENCES cash.bank_account (id), -- the PCSO account credited
    fund_code       NVARCHAR(30)     NOT NULL, -- the fund of the card payments and of the account
    settlement_date DATE             NOT NULL, -- the date the bank credited the account
    acquirer_ref    NVARCHAR(60)     NOT NULL, -- the acquiring bank's settlement or batch reference
    gross_amount    DECIMAL(19,4)    NOT NULL CONSTRAINT ck_card_settlement_gross CHECK (gross_amount > 0), -- the card payments settled
    fee_amount      DECIMAL(19,4)    NOT NULL CONSTRAINT ck_card_settlement_fee CHECK (fee_amount >= 0), -- the bank's merchant discount fee withheld
    net_amount      DECIMAL(19,4)    NOT NULL, -- gross less fee: the amount credited to the account
    journal_id      UNIQUEIDENTIFIER NOT NULL, -- the journal: Dr bank (net), Dr bank charges (fee), Cr card payments to be settled (gross)
    created_by      BIGINT           NOT NULL CONSTRAINT fk_card_settlement_user REFERENCES iam.fas_user (id), -- who recorded it
    created_at      DATETIME2(3)     NOT NULL, -- UTC, when it was recorded
    row_version     BIGINT           NOT NULL, -- optimistic lock
    CONSTRAINT ck_card_settlement_net CHECK (net_amount = gross_amount - fee_amount AND net_amount > 0),
    CONSTRAINT uq_card_settlement_ref UNIQUE (bank_account_id, acquirer_ref)
);
GO

ALTER TABLE cash.receipt_payment DROP CONSTRAINT ck_rp_check;
ALTER TABLE cash.receipt_payment DROP CONSTRAINT ck_rp_method;
GO
ALTER TABLE cash.receipt_payment ALTER COLUMN method NVARCHAR(20) NOT NULL;
GO
-- The card or transfer details of a payment at the counter (TOR 10.2.1 as extended by the demo for CL-021).
ALTER TABLE cash.receipt_payment ADD
    card_brand          NVARCHAR(20)  NULL, -- CARD: the card's brand (VISA, MASTERCARD, JCB, AMEX, UNIONPAY, BANCNET or OTHER)
    card_last4          NCHAR(4)      NULL, -- CARD: the last four digits of the card; the full number is never taken or kept
    terminal_id         NVARCHAR(30)  NULL, -- CARD: the ID of the card terminal that took the payment
    approval_code       NVARCHAR(20)  NULL, -- CARD: the approval code printed on the terminal's charge slip
    transfer_bank       NVARCHAR(200) NULL, -- BANK_TRANSFER: the payor's bank or e-wallet the transfer came from
    transfer_ref        NVARCHAR(60)  NULL, -- BANK_TRANSFER: the transfer's reference number (InstaPay, PESONet or the bank's)
    transfer_date       DATE          NULL, -- BANK_TRANSFER: the date the transfer was made
    credited_account_id BIGINT        NULL CONSTRAINT fk_rp_credited_account REFERENCES cash.bank_account (id), -- BANK_TRANSFER: the PCSO account the transfer credited
    card_settlement_id  BIGINT        NULL CONSTRAINT fk_rp_card_settlement REFERENCES cash.card_settlement (id); -- CARD: the settlement that brought it into a PCSO account
GO
ALTER TABLE cash.receipt_payment ADD CONSTRAINT ck_rp_method CHECK (method IN ('CASH', 'CHECK', 'CARD', 'BANK_TRANSFER'));
ALTER TABLE cash.receipt_payment ADD CONSTRAINT ck_rp_check CHECK (method <> 'CHECK' OR (check_no IS NOT NULL AND check_bank IS NOT NULL AND check_date IS NOT NULL));
ALTER TABLE cash.receipt_payment ADD CONSTRAINT ck_rp_card CHECK (method <> 'CARD' OR (card_brand IS NOT NULL AND terminal_id IS NOT NULL
    AND approval_code IS NOT NULL AND card_last4 LIKE '[0-9][0-9][0-9][0-9]'));
ALTER TABLE cash.receipt_payment ADD CONSTRAINT ck_rp_transfer CHECK (method <> 'BANK_TRANSFER' OR (transfer_bank IS NOT NULL
    AND transfer_ref IS NOT NULL AND transfer_date IS NOT NULL AND credited_account_id IS NOT NULL));
ALTER TABLE cash.receipt_payment ADD CONSTRAINT ck_rp_settlement CHECK (card_settlement_id IS NULL OR method = 'CARD');
GO
CREATE INDEX ix_rp_card_settlement ON cash.receipt_payment (method, card_settlement_id);
GO

-- Kept records (TOR 1.13): a settlement is not changed or deleted.
CREATE TRIGGER cash.trg_card_settlement_kept ON cash.card_settlement AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52871, 'A card settlement is kept as recorded and cannot be changed or deleted (TOR 1.13)', 1;
END;
GO
