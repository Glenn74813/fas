-- Increment 112: petty cash, TOR 17.1 and 17.2.
-- 1. TOR 17.1: the expenses a petty cash voucher paid are recorded against it by its unique PCV number
--    (cash.petty_cash_expense: the receipt, its supplier, date, account and amount). A voucher is either an EXPENSE
--    voucher (receipts given when it is paid) or an ADVANCE (cash given first, liquidated with receipts later); the
--    receipts are matched to the voucher's amount: unspent cash is returned to the fund (refund), an overspend is paid
--    out of it (additional). Only matched vouchers are replenished; the replenishment voucher charges their receipts.
-- 2. TOR 17.2: the balance as of any date needs when each voucher was replenished, liquidated or cancelled
--    (replenished_on, liquidated_on, cancelled_on); each replenishment keeps its computation: the cash on hand per books
--    when it was requested, the amount, the balance upon replenishment, the custodian's cash count and its variance
--    (cash.petty_cash_replenishment), and the balance when its check was released.
-- 3. Setting cash.petty-cash-liquidation (days to liquidate an advance, replenishment point, advances allowed, cash
--    count tolerance): none is seeded; a marked placeholder is shown on the Settings screen (CL-115).

ALTER TABLE cash.petty_cash_voucher ADD
    kind              NVARCHAR(10)   NOT NULL CONSTRAINT df_pcv_kind DEFAULT 'EXPENSE',
    liquidated_on     DATE           NULL,
    liquidated_by     BIGINT         NULL,
    expense_total     DECIMAL(19,4)  NULL,   -- the receipts matched to the voucher
    refund_amount     DECIMAL(19,4)  NULL,   -- unspent cash returned to the fund
    additional_amount DECIMAL(19,4)  NULL,   -- overspend paid out of the fund on liquidation
    replenished_on    DATE           NULL,
    cancelled_on      DATE           NULL;
GO

ALTER TABLE cash.petty_cash_voucher ADD CONSTRAINT ck_pcv_kind CHECK (kind IN ('EXPENSE', 'ADVANCE'));
ALTER TABLE cash.petty_cash_voucher ADD CONSTRAINT ck_pcv_liquidation CHECK (
    (liquidated_on IS NULL AND expense_total IS NULL AND refund_amount IS NULL AND additional_amount IS NULL)
    OR (liquidated_on IS NOT NULL AND expense_total IS NOT NULL AND expense_total > 0 AND refund_amount >= 0 AND additional_amount >= 0
        AND (refund_amount = 0 OR additional_amount = 0) AND expense_total = amount - refund_amount + additional_amount));
GO

-- Vouchers made before this increment were paid against receipts: their single expense is the voucher itself.
UPDATE cash.petty_cash_voucher
SET liquidated_on = pcv_date, liquidated_by = issued_by, expense_total = amount, refund_amount = 0, additional_amount = 0;

UPDATE v SET replenished_on = CAST(DATEADD(HOUR, 8, dv.paid_at) AS DATE)
FROM cash.petty_cash_voucher v JOIN ap.disbursement_voucher dv ON dv.public_id = v.replenishment_dv
WHERE v.status = 'REPLENISHED' AND dv.paid_at IS NOT NULL;
UPDATE cash.petty_cash_voucher SET replenished_on = pcv_date WHERE status = 'REPLENISHED' AND replenished_on IS NULL;
UPDATE cash.petty_cash_voucher SET cancelled_on = pcv_date WHERE status = 'CANCELLED';
GO

-- TOR 17.1: the receipts recorded against a voucher.
CREATE TABLE cash.petty_cash_expense (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_petty_cash_expense PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pce_public UNIQUE,
    voucher_id     BIGINT           NOT NULL CONSTRAINT fk_pce_voucher REFERENCES cash.petty_cash_voucher (id),
    line_no        INT              NOT NULL,
    expense_date   DATE             NOT NULL,
    receipt_type   NVARCHAR(20)     NOT NULL CONSTRAINT ck_pce_receipt_type CHECK (receipt_type IN
                       ('OFFICIAL_RECEIPT', 'SALES_INVOICE', 'CASH_INVOICE', 'CERTIFICATION', 'NONE')),
    receipt_no     NVARCHAR(60)     NULL,
    supplier_name  NVARCHAR(300)    NOT NULL,
    supplier_tin   NVARCHAR(20)     NULL,
    particulars    NVARCHAR(1000)   NOT NULL,
    account_code   NVARCHAR(50)     NOT NULL,
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pce_amount CHECK (amount > 0),
    recorded_by    BIGINT           NOT NULL,
    recorded_at    DATETIME2(3)     NOT NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT uq_pce_line UNIQUE (voucher_id, line_no)
);
CREATE INDEX ix_pce_receipt ON cash.petty_cash_expense (receipt_no) WHERE receipt_no IS NOT NULL;
GO

INSERT INTO cash.petty_cash_expense (public_id, voucher_id, line_no, expense_date, receipt_type, receipt_no, supplier_name, particulars,
                                     account_code, amount, recorded_by, recorded_at, row_version)
SELECT NEWID(), id, 1, pcv_date, 'NONE', NULL, payee, purpose, account_code, amount, issued_by, issued_at, 0
FROM cash.petty_cash_voucher;
GO

CREATE TRIGGER cash.trg_pce_kept ON cash.petty_cash_expense AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52112, 'Petty cash expenses are kept for the retention period and cannot be deleted (TOR 1.13; NAP GRDS)', 1;
END;
GO

-- TOR 17.2: each replenishment and its computation.
CREATE TABLE cash.petty_cash_replenishment (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_petty_cash_replenishment PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcr_public UNIQUE,
    fund_id           BIGINT           NOT NULL CONSTRAINT fk_pcr_fund REFERENCES cash.petty_cash_fund (id),
    dv_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcr_dv UNIQUE,
    requested_on      DATE             NOT NULL,
    imprest           DECIMAL(19,4)    NOT NULL,
    balance_before    DECIMAL(19,4)    NOT NULL,   -- cash on hand per books when requested
    amount            DECIMAL(19,4)    NOT NULL CONSTRAINT ck_pcr_amount CHECK (amount > 0),
    balance_after     DECIMAL(19,4)    NOT NULL,   -- balance upon replenishment (before + amount)
    advances_out      DECIMAL(19,4)    NOT NULL,   -- advances not yet liquidated, not replenished
    voucher_count     INT              NOT NULL,
    cash_counted      DECIMAL(19,4)    NULL,       -- the custodian's count of the cash on hand
    count_variance    DECIMAL(19,4)    NULL,       -- counted less per books: overage (+) or shortage (-)
    count_note        NVARCHAR(1000)   NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_pcr_status CHECK (status IN ('PENDING', 'RELEASED', 'WITHDRAWN')),
    released_on       DATE             NULL,
    balance_released  DECIMAL(19,4)    NULL,       -- balance as of the release date, after the replenishment
    requested_by      BIGINT           NOT NULL,
    requested_at      DATETIME2(3)     NOT NULL,
    row_version       BIGINT           NOT NULL
);
CREATE INDEX ix_pcr_fund ON cash.petty_cash_replenishment (fund_id, requested_on);
GO

-- Replenishments made before this increment, worked out from their vouchers (the balance before is not known: taken
-- as the imprest less what they replenished).
INSERT INTO cash.petty_cash_replenishment (public_id, fund_id, dv_id, requested_on, imprest, balance_before, amount, balance_after, advances_out,
                                           voucher_count, status, released_on, balance_released, requested_by, requested_at, row_version)
SELECT NEWID(), v.fund_id, v.replenishment_dv, MIN(dv.dv_date), f.imprest_amount, f.imprest_amount - SUM(v.amount), SUM(v.amount),
       f.imprest_amount, 0, COUNT(*), CASE WHEN MIN(v.status) = 'REPLENISHED' THEN 'RELEASED' ELSE 'PENDING' END,
       MIN(v.replenished_on), CASE WHEN MIN(v.status) = 'REPLENISHED' THEN f.imprest_amount END, MIN(v.issued_by), MIN(v.issued_at), 0
FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund f ON f.id = v.fund_id
JOIN ap.disbursement_voucher dv ON dv.public_id = v.replenishment_dv
WHERE v.replenishment_dv IS NOT NULL
GROUP BY v.fund_id, v.replenishment_dv, f.imprest_amount;
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('cash.petty-cash-liquidation', N'Petty cash advances and replenishment (TOR 17; GAM Vol. I ch. 6): JSON {"advancesAllowed": true, "liquidateWithinDays": 5, "replenishAtPercent": 25, "countTolerance": 0.00}: whether vouchers may be paid as advances liquidated later, the days within which an advance is liquidated, the cash on hand (as a percentage of the imprest) at or below which the fund is due for replenishment, and the cash count difference accepted without an explanation',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO
