-- Increment 58: the remaining gaps of the COA references review. Published read view of the chart of accounts (D §1),
-- so a module's data extraction can name an account without joining the accounting tables (the budget movements for
-- COA's computer-assisted audit, item 18).
CREATE VIEW acct.v_account AS
SELECT a.id, a.code, a.account_type,
       (SELECT TOP 1 v.name FROM acct.account_version v WHERE v.account_id = a.id ORDER BY v.valid_from DESC) AS name
FROM acct.account a;
GO

-- Intangible assets (GAM Vol. I ch. 11; PPSAS 31 / PAS 38): computer software, licences and the like, registered as a
-- class of property and amortized monthly like PPE, with the accounts PCSO's posting rules give the class.
ALTER TABLE fa.asset_class DROP CONSTRAINT ck_aclass_kind;
ALTER TABLE fa.asset_class ADD CONSTRAINT ck_aclass_kind CHECK (kind IN ('PPE', 'SEMI_EXPENDABLE', 'INTANGIBLE'));
ALTER TABLE fa.asset_class DROP CONSTRAINT ck_aclass_ppe;
ALTER TABLE fa.asset_class ADD CONSTRAINT ck_aclass_ppe CHECK (kind = 'SEMI_EXPENDABLE' OR depreciable = 0
    OR (useful_life_months > 0 AND residual_percent >= 0 AND residual_percent < 100));

-- Journals tagged as the correction of a prior-period error (PPSAS 3 / PAS 8: the comparative year is restated and the
-- correction goes to the opening balances) or as an adjustment the COA audit team asked for (an audit observation
-- memorandum or the annual audit report), items 12 and 22 of the COA references review.
CREATE TABLE acct.journal_tag (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_journal_tag PRIMARY KEY,
    journal_id    BIGINT           NOT NULL CONSTRAINT fk_jtag_journal REFERENCES acct.journal (id),
    kind          NVARCHAR(20)     NOT NULL CONSTRAINT ck_jtag_kind CHECK (kind IN ('PRIOR_PERIOD_ERROR', 'COA_AUDIT_ADJUSTMENT')),
    restates_year INT              NULL,             -- the earlier fiscal year a prior-period error correction restates
    reference     NVARCHAR(200)    NOT NULL,         -- e.g. the AOM number, or the finding that the error was found by
    tagged_by     BIGINT           NOT NULL CONSTRAINT fk_jtag_user REFERENCES iam.fas_user (id),
    tagged_at     DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_jtag UNIQUE (journal_id),
    CONSTRAINT ck_jtag_year CHECK ((kind = 'PRIOR_PERIOD_ERROR' AND restates_year IS NOT NULL) OR (kind = 'COA_AUDIT_ADJUSTMENT' AND restates_year IS NULL))
);

INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:journal:tag', 'accounting', N'Tag or untag a posted journal as a prior-period error correction or a COA audit adjustment');
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'acct:journal:tag' FROM iam.role r WHERE r.code = 'CHIEF_ACCOUNTANT';

-- Leases where PCSO is the lessee, measured under PFRS 16 (item 12): the lease liability is the present value of the
-- rentals at the discount rate PCSO sets, the right-of-use asset the liability plus initial direct costs. Once
-- approved, recognition is posted; each month-end then posts the interest on the liability and the depreciation of
-- the right-of-use asset (the rentals themselves are paid by voucher, charged to the lease liability).
CREATE TABLE fa.lease_measurement (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_lease_meas PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_lease_meas_public UNIQUE,
    lease_id         BIGINT           NOT NULL CONSTRAINT fk_lease_meas_lease REFERENCES fa.lease (id),
    commencement     DATE             NOT NULL,
    term_months      INT              NOT NULL CONSTRAINT ck_lease_meas_term CHECK (term_months BETWEEN 1 AND 600),
    monthly_payment  DECIMAL(19,4)    NOT NULL CONSTRAINT ck_lease_meas_pay CHECK (monthly_payment > 0),
    annual_rate      DECIMAL(9,6)     NOT NULL CONSTRAINT ck_lease_meas_rate CHECK (annual_rate >= 0 AND annual_rate < 100),  -- % a year
    direct_costs     DECIMAL(19,4)    NOT NULL CONSTRAINT ck_lease_meas_costs CHECK (direct_costs >= 0),
    liability        DECIMAL(19,4)    NOT NULL,
    rou_asset        DECIMAL(19,4)    NOT NULL,
    basis            NVARCHAR(1000)   NOT NULL,       -- how the rate was set (incremental borrowing rate, implicit rate)
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_lease_meas_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    prepared_by      BIGINT           NOT NULL,
    prepared_at      DATETIME2(3)     NOT NULL,
    decided_by       BIGINT           NULL,
    decided_at       DATETIME2(3)     NULL,
    decision_reason  NVARCHAR(1000)   NULL,
    CONSTRAINT ck_lease_meas_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_lease_meas_open ON fa.lease_measurement (lease_id) WHERE status IN ('PENDING', 'APPROVED');

CREATE TABLE fa.lease_posting (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_lease_posting PRIMARY KEY,
    measurement_id  BIGINT           NOT NULL CONSTRAINT fk_lease_posting_meas REFERENCES fa.lease_measurement (id),
    month_end       DATE             NOT NULL,
    interest        DECIMAL(19,4)    NOT NULL,
    depreciation    DECIMAL(19,4)    NOT NULL,
    liability_after DECIMAL(19,4)    NOT NULL,
    journal_id      UNIQUEIDENTIFIER NOT NULL,
    posted_at       DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_lease_posting UNIQUE (measurement_id, month_end)
);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'FA_LEASE', N'Lease measurement (PFRS 16)', N'A lease measured as a right-of-use asset and a lease liability', 0);
INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V8_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'FA_LEASE';
INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Chief accountant approval', 'fa:impairment:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'FA_LEASE' AND v.version_no = 1;

-- Investments register (item 12; GAM Vol. I ch. 9): placements of cash in time deposits, treasury bills and bonds,
-- recorded from the bank account the cash leaves, approved like a fund transfer, with interest accrued each month-end
-- and the proceeds recorded at maturity. Accounts come from the posting rules PCSO approves (INVESTMENT/...).
CREATE TABLE cash.investment (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_investment PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_investment_public UNIQUE,
    kind               NVARCHAR(16)     NOT NULL CONSTRAINT ck_inv_kind CHECK (kind IN ('TIME_DEPOSIT', 'TREASURY_BILL', 'TREASURY_BOND', 'OTHER')),
    issuer             NVARCHAR(200)    NOT NULL,
    reference          NVARCHAR(100)    NOT NULL,       -- certificate or confirmation number
    bank_account_id    BIGINT           NOT NULL CONSTRAINT fk_investment_bank REFERENCES cash.bank_account (id),
    fund_code          NVARCHAR(30)     NOT NULL,
    face_value         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_inv_face CHECK (face_value > 0),
    cost               DECIMAL(19,4)    NOT NULL CONSTRAINT ck_inv_cost CHECK (cost > 0),
    annual_rate        DECIMAL(9,6)     NOT NULL CONSTRAINT ck_inv_rate CHECK (annual_rate >= 0 AND annual_rate < 100),
    placed_on          DATE             NOT NULL,
    matures_on         DATE             NOT NULL,
    status             NVARCHAR(10)     NOT NULL CONSTRAINT ck_inv_status CHECK (status IN ('PENDING', 'ACTIVE', 'MATURED', 'REJECTED', 'CANCELLED')),
    accrued_to         DATE             NULL,           -- interest accrued up to this month-end
    accrued_interest   DECIMAL(19,4)    NOT NULL CONSTRAINT df_inv_accrued DEFAULT 0,
    proceeds           DECIMAL(19,4)    NULL,
    matured_on         DATE             NULL,
    placement_journal  UNIQUEIDENTIFIER NULL,
    maturity_journal   UNIQUEIDENTIFIER NULL,
    prepared_by        BIGINT           NOT NULL,
    prepared_at        DATETIME2(3)     NOT NULL,
    decided_by         BIGINT           NULL,
    decision_reason    NVARCHAR(1000)   NULL,
    CONSTRAINT ck_inv_dates CHECK (matures_on > placed_on),
    CONSTRAINT ck_inv_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_investment_ref ON cash.investment (issuer, reference) WHERE status IN ('PENDING', 'ACTIVE', 'MATURED');

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CASH_INVESTMENT', N'Investment placement', N'Cash placed in a time deposit, treasury bill or bond', 0);
INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V8_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type = 'CASH_INVESTMENT';
INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Treasurer approval', 'cash:transfer:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'CASH_INVESTMENT' AND v.version_no = 1;

-- Replacing a lost or stale check (item 22; GAM Vol. I ch. 6): a lost check is taken off the bank balance like a stale
-- one, and a replacement check is issued to the same payee for the same voucher, paying the stale-checks liability.
DROP INDEX uq_check_dv ON chk.[check];
CREATE UNIQUE INDEX uq_check_dv ON chk.[check] (dv_id) WHERE status <> 'CANCELLED' AND status <> 'STALE';

CREATE TABLE chk.check_replacement (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_check_replacement PRIMARY KEY,
    old_check_id    BIGINT           NOT NULL CONSTRAINT fk_crep_old REFERENCES chk.[check] (id),
    new_check_id    BIGINT           NOT NULL CONSTRAINT fk_crep_new REFERENCES chk.[check] (id),
    reason          NVARCHAR(1000)   NOT NULL,
    replaced_by     BIGINT           NOT NULL,
    replaced_at     DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_crep_old UNIQUE (old_check_id),
    CONSTRAINT uq_crep_new UNIQUE (new_check_id)
);

GO
-- Published read view of the roles granted (D §1), for the periodic review of user access (item 22; COA Circular
-- 2021-009 on IT controls): who holds which role, where, since when, and when they last signed in.
CREATE VIEW iam.v_role_grant AS
SELECT g.id, u.display_name AS user_name, u.upn, u.status AS user_status, u.last_login_at, u.account_type, r.code AS role_code, r.name AS role_name,
       g.org_unit_id, g.include_descendants, g.fund_code, g.valid_from, g.valid_to, g.status
FROM iam.role_grant g JOIN iam.fas_user u ON u.id = g.user_id JOIN iam.role r ON r.id = g.role_id;
GO

-- The day of the following month by which taxes withheld in a month are remitted to the BIR (a BIR rule PCSO sets;
-- none seeded), for the schedule of taxes withheld due to the BIR (item 22).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ap.withholding-remittance-day', N'Day of the following month by which taxes withheld in a month are due to the BIR (e.g. 10), shown on the schedule of taxes withheld',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
