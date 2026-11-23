-- How each voucher is being paid (by check or in cash), so it is never paid twice; and vouchers paid in cash by the
-- disbursing officer (TOR 10.1.14(13): other cash payments in the Cash Disbursement Record).
ALTER TABLE ap.disbursement_voucher ADD payment_method NVARCHAR(10) NULL CONSTRAINT ck_dv_payment_method CHECK (payment_method IN ('CHECK', 'CASH')),
    payment_ref NVARCHAR(60) NULL;
GO
UPDATE dv SET payment_method = 'CHECK', payment_ref = LEFT(b.code + ':' + c.check_no, 60)
FROM ap.disbursement_voucher dv
JOIN chk.[check] c ON c.dv_id = dv.id AND c.status <> 'CANCELLED'
JOIN cash.bank_account b ON b.id = c.bank_account_id;

CREATE TABLE cash.cash_payment (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cash_payment PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cash_payment_public UNIQUE,
    dv_id            BIGINT           NOT NULL CONSTRAINT uq_cash_payment_dv UNIQUE,     -- one cash payment per voucher
    dv_no            NVARCHAR(60)     NOT NULL,
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_cpay_fund REFERENCES org.fund (code),
    payment_date     DATE             NOT NULL,
    payee            NVARCHAR(300)    NOT NULL,
    received_by      NVARCHAR(300)    NOT NULL,
    particulars      NVARCHAR(2000)   NOT NULL,
    amount           DECIMAL(19,4)    NOT NULL CONSTRAINT ck_cpay_amount CHECK (amount > 0),
    cash_account     NVARCHAR(50)     NOT NULL,
    journal_id       UNIQUEIDENTIFIER NOT NULL,
    paid_by          BIGINT           NOT NULL CONSTRAINT fk_cpay_paid_by REFERENCES iam.fas_user (id),
    created_at       DATETIME2(3)     NOT NULL,
    row_version      BIGINT           NOT NULL
);
CREATE INDEX ix_cash_payment_date ON cash.cash_payment (payment_date, fund_code);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('cash:payment:disburse', 'cashmanagement', N'Pay approved disbursement vouchers in cash');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'cash:payment:disburse' FROM iam.role r WHERE r.code = 'DISBURSING_OFFICER';
-- the disbursing officer sees the approved vouchers to pay them in cash
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'ap:dv:read' FROM iam.role r WHERE r.code = 'DISBURSING_OFFICER'
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'ap:dv:read');
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'cash:report:read' FROM iam.role r WHERE r.code = 'DISBURSING_OFFICER'
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'cash:report:read');

-- The Monthly Accomplishment Report across modules (TOR 10.1.14(1)) and the cash-flow forecast (MP-6.2-10).
INSERT INTO iam.permission (code, module, description) VALUES
    ('rpt:accomplishment:read', 'financialreporting', N'View the accomplishment report of every module and the cash-flow forecast');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'rpt:accomplishment:read' FROM iam.role r WHERE r.code IN ('CHIEF_ACCOUNTANT', 'CONTROLLER', 'AUDITOR', 'TREASURER', 'ACCOUNTANT');

-- PCSO as withholding agent on BIR Form 2307 (not seeded).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.withholding-agent', N'PCSO as withholding agent on BIR Form 2307: JSON {"tin" (with branch code), "name" (registered name), "address", "zip", "signatoryName", "signatoryTin", "signatoryTitle"}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
