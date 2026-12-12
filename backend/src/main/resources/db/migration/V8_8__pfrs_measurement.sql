-- Increment 67: the rest of PFRS measurement (TOR 1.1). Investment property (PAS 40, cost model), non-current assets
-- held for sale (PFRS 5), the revaluation model as a class policy (PAS 16 ¶31-42), borrowing costs capitalised on
-- qualifying assets (PAS 23), investments classified and measured under PFRS 9 (amortised cost with the effective
-- interest method, fair value through OCI or profit or loss, expected credit losses), net operating loss carry-over and
-- excess minimum corporate income tax carried forward (PAS 12; NIRC Sec. 34(D)(3), 27(E)(2); RR 14-2001, RR 25-2020),
-- and the PFRS 18 categories of income and expenses as a setting. Every measurement is prepared by one person and
-- posted when another approves it; accounts come from posting rules PCSO approves (FA, HFS, REVALUATION, BORROWING,
-- INVESTMENT).

-- Investment property (PAS 40 ¶5): land or buildings held to earn rentals or for capital appreciation, carried at cost
-- less depreciation and impairment (the cost model, PAS 40 ¶56) in the 105 accounts of the COA chart.
ALTER TABLE fa.asset_class DROP CONSTRAINT ck_aclass_kind;
ALTER TABLE fa.asset_class ADD CONSTRAINT ck_aclass_kind CHECK (kind IN ('PPE', 'SEMI_EXPENDABLE', 'INTANGIBLE', 'INVESTMENT_PROP'));
-- The measurement model of the class after recognition (PAS 16 ¶29): cost, or revaluation for a whole class of PPE.
ALTER TABLE fa.asset_class ADD measurement NVARCHAR(12) NOT NULL CONSTRAINT df_aclass_measurement DEFAULT 'COST'
    CONSTRAINT ck_aclass_measurement CHECK (measurement IN ('COST', 'REVALUATION'));
GO
ALTER TABLE fa.asset_class ADD CONSTRAINT ck_aclass_reval_kind CHECK (measurement = 'COST' OR kind = 'PPE');

-- held_for_sale: classified under PFRS 5, no longer depreciated (¶25) and carried in the 111 accounts.
-- revaluation_surplus: what the asset has credited to the revaluation surplus (equity) and not yet used (PAS 16 ¶39-40).
-- fair_value*: the latest fair value of investment property, for the disclosure PAS 40 ¶79(e) asks under the cost model.
ALTER TABLE fa.asset ADD held_for_sale BIT NOT NULL CONSTRAINT df_asset_hfs DEFAULT 0;
ALTER TABLE fa.asset ADD revaluation_surplus DECIMAL(19,4) NOT NULL CONSTRAINT df_asset_reval_surplus DEFAULT 0;
ALTER TABLE fa.asset ADD fair_value DECIMAL(19,2) NULL;
ALTER TABLE fa.asset ADD fair_value_on DATE NULL;
ALTER TABLE fa.asset ADD fair_value_level TINYINT NULL CONSTRAINT ck_asset_fv_level CHECK (fair_value_level IN (1, 2, 3));
ALTER TABLE fa.asset ADD fair_value_basis NVARCHAR(1000) NULL;

ALTER TABLE fa.asset_event DROP CONSTRAINT ck_aevent_type;
ALTER TABLE fa.asset_event ADD CONSTRAINT ck_aevent_type CHECK (event_type IN
    ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED',
     'IMPAIRED', 'TAGGED', 'COUNTED', 'REPAIR', 'IMPROVED', 'RECLASSIFIED', 'LIFE_ENDED', 'LOSS_REPORTED', 'RELIEF', 'GATE_PASS',
     'HELD_FOR_SALE', 'DECLASSIFIED', 'REVALUED', 'CAPITALISED', 'FAIR_VALUE'));

-- A PFRS measurement of one asset, prepared by one person and approved (and posted) by another:
--   HFS_CLASSIFY   PFRS 5 ¶6-15: held for sale at the lower of carrying amount and fair value less costs to sell
--   HFS_REMEASURE  PFRS 5 ¶20-21: a later write-down, or a gain up to the losses recognised before
--   HFS_DECLASSIFY PFRS 5 ¶26-29: no longer held for sale; back to PPE, catching up the depreciation not charged
--   HFS_SALE       PFRS 5 / PAS 16 ¶67-72: sold, with the gain or loss on the sale
--   REVALUATION    PAS 16 ¶31-42: carried at the revalued amount (elimination of accumulated depreciation, ¶35(b))
--   BORROWING_COST PAS 23 ¶8-25: borrowing costs capitalised on a qualifying asset under construction
--   IP_FAIR_VALUE  PAS 40 ¶79(e), PFRS 13 ¶93: fair value of investment property disclosed under the cost model (no journal)
CREATE TABLE fa.asset_measure (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_asset_measure PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_asset_measure_public UNIQUE,
    asset_id         BIGINT           NOT NULL CONSTRAINT fk_asset_measure_asset REFERENCES fa.asset (id),
    kind             NVARCHAR(16)     NOT NULL CONSTRAINT ck_asset_measure_kind CHECK (kind IN
                         ('HFS_CLASSIFY', 'HFS_REMEASURE', 'HFS_DECLASSIFY', 'HFS_SALE', 'REVALUATION', 'BORROWING_COST', 'IP_FAIR_VALUE')),
    measure_date     DATE             NOT NULL,
    carrying_amount  DECIMAL(19,2)    NOT NULL,       -- before the measurement; recomputed at approval
    fair_value       DECIMAL(19,2)    NULL,           -- fair value (HFS, revaluation, investment property)
    costs_to_sell    DECIMAL(19,2)    NULL,           -- HFS: incremental costs of the sale
    fair_value_level TINYINT          NULL CONSTRAINT ck_asset_measure_level CHECK (fair_value_level IN (1, 2, 3)),
    amount           DECIMAL(19,2)    NULL,           -- HFS_SALE: proceeds; BORROWING_COST: the amount capitalised
    profit_effect    DECIMAL(19,2)    NULL,           -- gain (+) or loss (-) in profit or loss, set at approval
    surplus_change   DECIMAL(19,2)    NULL,           -- REVALUATION: change in the revaluation surplus (equity)
    rate             DECIMAL(9,6)     NULL,           -- BORROWING_COST: capitalisation rate, % a year (PAS 23 ¶14)
    period_from      DATE             NULL,           -- BORROWING_COST: capitalisation period (PAS 23 ¶17-25)
    period_to        DATE             NULL,
    expenditure      DECIMAL(19,2)    NULL,           -- BORROWING_COST: weighted average accumulated expenditure on the asset
    borrowing        NVARCHAR(300)    NULL,           -- BORROWING_COST: the borrowing (loan agreement)
    basis            NVARCHAR(1000)   NOT NULL,       -- appraisal, board approval of the sale plan, loan agreement
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_asset_measure_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_asset_measure_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_asset_measure_approver REFERENCES iam.fas_user (id),
    approved_at      DATETIME2(3)     NULL,
    decision_reason  NVARCHAR(1000)   NULL,
    CONSTRAINT ck_asset_measure_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by),
    CONSTRAINT ck_asset_measure_period CHECK (period_to IS NULL OR period_to >= period_from)
);
CREATE UNIQUE INDEX uq_asset_measure_open ON fa.asset_measure (asset_id) WHERE status = 'PENDING';

-- A change of a class's measurement model (PAS 16 ¶29, ¶36: a whole class; PAS 8 ¶17: applied as a revaluation).
CREATE TABLE fa.class_measurement_change (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_class_meas PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_class_meas_public UNIQUE,
    class_id         BIGINT           NOT NULL CONSTRAINT fk_class_meas_class REFERENCES fa.asset_class (id),
    measurement      NVARCHAR(12)     NOT NULL CONSTRAINT ck_class_meas_model CHECK (measurement IN ('COST', 'REVALUATION')),
    reason           NVARCHAR(1000)   NOT NULL,
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_class_meas_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_class_meas_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_class_meas_approver REFERENCES iam.fas_user (id),
    approved_at      DATETIME2(3)     NULL,
    CONSTRAINT ck_class_meas_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_class_meas_open ON fa.class_measurement_change (class_id) WHERE status = 'PENDING';

-- Investments under PFRS 9: the classification (¶4.1.1-4.1.5), the effective interest rate computed from the cost, face
-- value, nominal rate and dates (¶5.4.1, Appendix A), the discount or premium amortised so far, the fair value
-- adjustment (FVOCI, FVTPL), the expected credit loss allowance and its stage (¶5.5), and the latest fair value with
-- its level in the PFRS 13 hierarchy (¶72-90). annual_rate is the nominal (coupon) rate on the face value.
ALTER TABLE cash.investment ADD classification NVARCHAR(16) NOT NULL CONSTRAINT df_inv_classification DEFAULT 'AMORTISED_COST'
    CONSTRAINT ck_inv_classification CHECK (classification IN ('AMORTISED_COST', 'FVOCI', 'FVTPL'));
ALTER TABLE cash.investment ADD business_model NVARCHAR(1000) NULL;
ALTER TABLE cash.investment ADD effective_rate DECIMAL(12,8) NULL;
ALTER TABLE cash.investment ADD amortisation DECIMAL(19,4) NOT NULL CONSTRAINT df_inv_amortisation DEFAULT 0;
ALTER TABLE cash.investment ADD fair_value_adjustment DECIMAL(19,4) NOT NULL CONSTRAINT df_inv_fv_adjustment DEFAULT 0;
ALTER TABLE cash.investment ADD ecl_allowance DECIMAL(19,4) NOT NULL CONSTRAINT df_inv_ecl DEFAULT 0;
ALTER TABLE cash.investment ADD ecl_stage TINYINT NOT NULL CONSTRAINT df_inv_ecl_stage DEFAULT 1 CONSTRAINT ck_inv_ecl_stage CHECK (ecl_stage IN (1, 2, 3));
ALTER TABLE cash.investment ADD fair_value DECIMAL(19,4) NULL;
ALTER TABLE cash.investment ADD fair_value_on DATE NULL;
ALTER TABLE cash.investment ADD fair_value_level TINYINT NULL CONSTRAINT ck_inv_fv_level CHECK (fair_value_level IN (1, 2, 3));

-- A fair value remeasurement or an expected credit loss assessment of one investment, approved by another person.
CREATE TABLE cash.investment_valuation (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_inv_valuation PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_inv_valuation_public UNIQUE,
    investment_id    BIGINT           NOT NULL CONSTRAINT fk_inv_valuation_inv REFERENCES cash.investment (id),
    kind             NVARCHAR(10)     NOT NULL CONSTRAINT ck_inv_valuation_kind CHECK (kind IN ('FAIR_VALUE', 'ECL')),
    valued_on        DATE             NOT NULL,
    fair_value       DECIMAL(19,4)    NULL,
    fair_value_level TINYINT          NULL CONSTRAINT ck_inv_valuation_level CHECK (fair_value_level IN (1, 2, 3)),
    stage            TINYINT          NULL CONSTRAINT ck_inv_valuation_stage CHECK (stage IN (1, 2, 3)),
    rate             DECIMAL(9,6)     NULL,           -- ECL: the 12-month (stage 1) or lifetime (stages 2, 3) loss rate
    exposure         DECIMAL(19,4)    NULL,           -- ECL: gross carrying amount assessed
    required         DECIMAL(19,4)    NOT NULL,       -- fair value, or the allowance required
    adjustment       DECIMAL(19,4)    NOT NULL,       -- what is posted
    basis            NVARCHAR(1000)   NOT NULL,       -- quoted price source, valuation technique, credit rating evidence
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_inv_valuation_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    journal_id       UNIQUEIDENTIFIER NULL,
    journal_no       NVARCHAR(40)     NULL,
    prepared_by      BIGINT           NOT NULL CONSTRAINT fk_inv_valuation_preparer REFERENCES iam.fas_user (id),
    prepared_at      DATETIME2(3)     NOT NULL,
    approved_by      BIGINT           NULL CONSTRAINT fk_inv_valuation_approver REFERENCES iam.fas_user (id),
    approved_at      DATETIME2(3)     NULL,
    CONSTRAINT ck_inv_valuation_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_inv_valuation_open ON cash.investment_valuation (investment_id) WHERE status = 'PENDING';

-- Net operating loss carry-over and excess MCIT carried forward from each income tax computation, and their use.
ALTER TABLE rpt.income_tax ADD nolco_applied DECIMAL(19,2) NOT NULL CONSTRAINT df_income_tax_nolco DEFAULT 0;
ALTER TABLE rpt.income_tax ADD mcit_credit DECIMAL(19,2) NOT NULL CONSTRAINT df_income_tax_mcit_credit DEFAULT 0;
ALTER TABLE rpt.income_tax ADD carryover_asset DECIMAL(19,2) NOT NULL CONSTRAINT df_income_tax_carryover DEFAULT 0;

CREATE TABLE rpt.tax_carryover (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_tax_carryover PRIMARY KEY,
    income_tax_id    BIGINT           NOT NULL CONSTRAINT fk_tax_carryover_tax REFERENCES rpt.income_tax (id),
    kind             NVARCHAR(5)      NOT NULL CONSTRAINT ck_tax_carryover_kind CHECK (kind IN ('NOLCO', 'MCIT')),
    year_no          INT              NOT NULL,       -- the year of the loss or of the excess MCIT
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_tax_carryover_fund REFERENCES org.fund (code),
    amount           DECIMAL(19,2)    NOT NULL CONSTRAINT ck_tax_carryover_amount CHECK (amount > 0),
    expires_year     INT              NOT NULL,       -- the last year it may be used: +3, or +5 for 2020 and 2021 losses
    CONSTRAINT uq_tax_carryover UNIQUE (income_tax_id, kind)
);

CREATE TABLE rpt.tax_carryover_use (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_tax_carryover_use PRIMARY KEY,
    carryover_id     BIGINT           NOT NULL CONSTRAINT fk_tax_use_carryover REFERENCES rpt.tax_carryover (id),
    income_tax_id    BIGINT           NOT NULL CONSTRAINT fk_tax_use_tax REFERENCES rpt.income_tax (id),
    amount           DECIMAL(19,2)    NOT NULL CONSTRAINT ck_tax_use_amount CHECK (amount > 0),
    CONSTRAINT uq_tax_carryover_use UNIQUE (carryover_id, income_tax_id)
);

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('cash.investment-ecl-rates', N'Expected credit loss rates of investments (PFRS 9 ¶5.5): JSON {"rates": [{"kind": "TIME_DEPOSIT", "stage1": 0.001, "stage2": 0.02, "stage3": 0.45}], "basis": "..."}; stage 1 is the 12-month rate, stages 2 and 3 lifetime',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('fr.pfrs18-categories', N'PFRS 18 categories of income and expenses (effective 1 January 2027): JSON {"investing": ["account codes"], "financing": ["account codes"], "basis": "..."}; the rest of income and expenses (except income tax) is operating',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
