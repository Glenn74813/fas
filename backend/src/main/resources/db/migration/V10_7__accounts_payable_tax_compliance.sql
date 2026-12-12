-- Increment 87, accounts payable (TOR 11.1-11.10). Defaults from public law are built into the code and used until
-- PCSO approves its own effective-dated version of each setting below (docs/phase1/tor-1-gap-closure.md, Increment 87).

-- 11.3: a supplier's exemption from withholding, on the strength of a certificate (e.g. a BIR Certificate of Tax
-- Exemption, a BOI registration or a tax treaty relief ruling), recorded by one person and approved by another. An
-- approved exemption in force on a voucher's date removes the taxes it covers (all of them when tax_codes is NULL).
CREATE TABLE ap.tax_exemption (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_tax_exemption PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_tax_exemption_public UNIQUE,
    supplier_id     BIGINT           NOT NULL CONSTRAINT fk_tax_exemption_supplier REFERENCES sup.supplier (id),
    certificate_no  NVARCHAR(60)     NOT NULL,
    issued_by       NVARCHAR(200)    NOT NULL,
    legal_basis     NVARCHAR(500)    NOT NULL,
    tax_codes       NVARCHAR(400)    NULL, -- comma-separated tax table codes covered; NULL = every withholding tax
    valid_from      DATE             NOT NULL,
    valid_to        DATE             NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_tax_exemption_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'REVOKED')),
    recorded_by     BIGINT           NOT NULL CONSTRAINT fk_tax_exemption_recorder REFERENCES iam.fas_user (id),
    recorded_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_tax_exemption_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_tax_exemption_period CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_tax_exemption_sod CHECK (decided_by IS NULL OR decided_by <> recorded_by)
);
CREATE INDEX ix_tax_exemption_supplier ON ap.tax_exemption (supplier_id, status, valid_from);
GO

-- The exemption a voucher's withholding was computed under, shown on the voucher and in the BIR reports.
ALTER TABLE ap.disbursement_voucher ADD tax_exemption_id BIGINT NULL CONSTRAINT fk_dv_tax_exemption REFERENCES ap.tax_exemption (id); -- the approved exemption certificate the voucher's withholding was computed under (TOR 11.3)
GO

-- 11.5: the local government units that receive shares of the Charity Fund: provinces, cities and municipalities
-- (a municipality names its province), each paid through a payee in the supplier master.
CREATE TABLE ap.lgu (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_lgu PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_lgu_public UNIQUE,
    code        NVARCHAR(30)     NOT NULL CONSTRAINT uq_lgu_code UNIQUE, -- e.g. the PSGC code
    name        NVARCHAR(200)    NOT NULL,
    lgu_type    NVARCHAR(12)     NOT NULL CONSTRAINT ck_lgu_type CHECK (lgu_type IN ('PROVINCE', 'CITY', 'MUNICIPALITY')),
    province_id BIGINT           NULL CONSTRAINT fk_lgu_province REFERENCES ap.lgu (id),
    region      NVARCHAR(60)     NULL,
    supplier_id BIGINT           NULL CONSTRAINT fk_lgu_supplier REFERENCES sup.supplier (id), -- the payee of its vouchers
    active      BIT              NOT NULL,
    created_by  BIGINT           NOT NULL,
    created_at  DATETIME2(3)     NOT NULL,
    row_version BIGINT           NOT NULL,
    CONSTRAINT ck_lgu_province CHECK (lgu_type <> 'MUNICIPALITY' OR province_id IS NOT NULL)
);
GO

-- 11.5: the city or municipality where each sales agent (outlet) sells, which decides the LGU its sales count for.
CREATE TABLE ap.lgu_agent (
    agent_id    BIGINT       NOT NULL CONSTRAINT pk_lgu_agent PRIMARY KEY CONSTRAINT fk_lgu_agent_agent REFERENCES ar.agent (id),
    lgu_id      BIGINT       NOT NULL CONSTRAINT fk_lgu_agent_lgu REFERENCES ap.lgu (id),
    assigned_by BIGINT       NOT NULL,
    assigned_at DATETIME2(3) NOT NULL
);
CREATE INDEX ix_lgu_agent_lgu ON ap.lgu_agent (lgu_id);
GO

-- 11.4 and 11.5: a monthly computation, prepared by one person and approved by another before any voucher is made:
-- DST (documentary stamp tax on the month's retail receipts, BIR Form 2000) or LGU (the LGUs' shares of the Charity Fund).
CREATE TABLE ap.tax_computation (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_tax_computation PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_tax_computation_public UNIQUE,
    kind            NVARCHAR(4)      NOT NULL CONSTRAINT ck_tax_computation_kind CHECK (kind IN ('DST', 'LGU')),
    period_month    DATE             NOT NULL, -- first day of the month computed
    status          NVARCHAR(18)     NOT NULL CONSTRAINT ck_tax_computation_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'VOUCHERED')),
    basis           NVARCHAR(1000)   NOT NULL, -- the setting used: approved version or the built-in legal default, with its source
    setting_version UNIQUEIDENTIFIER NULL,     -- NULL = the built-in legal default
    receipts        DECIMAL(19,4)    NOT NULL,
    amount          DECIMAL(19,4)    NOT NULL,
    due_date        DATE             NULL,
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_tax_computation_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_tax_computation_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_tax_computation_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
-- one live computation per kind and month (a rejected one can be prepared again)
CREATE UNIQUE INDEX ux_tax_computation_live ON ap.tax_computation (kind, period_month) WHERE status IN ('PENDING_APPROVAL', 'APPROVED', 'VOUCHERED');
GO

-- A line of a computation: for DST, one game (receipts, ticket price, tickets, tax per ticket); for LGU shares, one
-- LGU and game (Charity Fund base, rate, share). voucher_id is the voucher generated for it.
CREATE TABLE ap.tax_computation_line (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_tax_computation_line PRIMARY KEY,
    computation_id BIGINT          NOT NULL CONSTRAINT fk_tcl_computation REFERENCES ap.tax_computation (id),
    line_no        INT             NOT NULL,
    game_code      NVARCHAR(30)    NOT NULL,
    lgu_id         BIGINT          NULL CONSTRAINT fk_tcl_lgu REFERENCES ap.lgu (id),
    share_role     NVARCHAR(30)    NULL,  -- LGU: CITY, MUNICIPALITY, PROVINCE
    receipts       DECIMAL(19,4)   NOT NULL,
    base_amount    DECIMAL(19,4)   NOT NULL, -- DST: tickets; LGU: Charity Fund share of the receipts
    rate           DECIMAL(19,6)   NOT NULL, -- DST: tax per ticket; LGU: share rate
    ticket_price   DECIMAL(19,4)   NULL,
    amount         DECIMAL(19,4)   NOT NULL CONSTRAINT ck_tcl_amount CHECK (amount >= 0),
    voucher_id     BIGINT          NULL CONSTRAINT fk_tcl_voucher REFERENCES ap.disbursement_voucher (id),
    CONSTRAINT uq_tcl_line UNIQUE (computation_id, line_no)
);
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.dv-fund-prefixes', N'Prefix of each fund in disbursement voucher numbers ({FUNDPREFIX} in the DISBURSEMENT_VOUCHER series): JSON {"CHARITY": "CF", "PRIZE": "PF", "OPERATING": "OF"}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ap.dst', N'Documentary stamp tax on retail receipts (NIRC Sec. 190 as amended by RA 10963): JSON {"rate": 0.20, "perPeso": 1.00, "ticketPrices": {"LOTTO": 20}, "dueDays": 5, "fund": "OPERATING", "expenseAccount": "50215010", "payeeSupplierCode": "BIR"}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ap.lgu-shares', N'LGU shares of the Charity Fund (EO 357 s. 1996 for lotto; STL Revised IRR): JSON {"base": "NET_SHARE", "fund": "CHARITY", "expenseAccount": "50214030", "rules": [{"productLines": ["LOTTO"], "city": 0.05, "municipality": 0.03, "provinceOfMunicipality": 0.02, "provinceOfCity": 0}]}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('ap.remittance-agencies', N'Remittance reports per agency (TOR 11.8): JSON list of {"code", "name", "accounts": ["20201020"], "columns": ["dvNo", ...], "dueDay": 10, "basis"}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ap:tax:prepare', 'accountspayable', N'Prepare the monthly DST and LGU share computations, record tax exemptions and keep the LGU list'),
    ('ap:tax:approve', 'accountspayable', N'Approve DST and LGU share computations and tax exemptions prepared by someone else'),
    ('ap:tax:confidential', 'accountspayable', N'See payees'' full TINs in tax reports and download BIR alphalist files (each access is logged)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('AP_CLERK', 'ap:tax:prepare'), ('CHIEF_ACCOUNTANT', 'ap:tax:approve'), ('CONTROLLER', 'ap:tax:approve'),
             ('CHIEF_ACCOUNTANT', 'ap:tax:confidential'), ('CONTROLLER', 'ap:tax:confidential')) AS p (role_code, code)
  ON p.role_code = r.code;
GO
