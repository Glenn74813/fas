-- Leases of real property (TOR 22.9.1(16)): what PCSO leases out (as lessor) or rents (as lessee), with the rental
-- terms, for the Report on Lease of Real Properties. The other forms of TOR 22.9.1 are reports over the register.
CREATE TABLE fa.lease (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_lease PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_lease_public UNIQUE,
    role             NVARCHAR(8)      NOT NULL CONSTRAINT ck_lease_role CHECK (role IN ('LESSOR', 'LESSEE')),
    property         NVARCHAR(500)    NOT NULL,          -- building, lot or space
    location         NVARCHAR(500)    NOT NULL,
    area_sqm         DECIMAL(19,4)    NULL,
    asset_id         BIGINT           NULL CONSTRAINT fk_lease_asset REFERENCES fa.asset (id),   -- PCSO's own property leased out
    party            NVARCHAR(300)    NOT NULL,          -- the lessee (PCSO as lessor) or the lessor (PCSO as lessee)
    contract_no      NVARCHAR(100)    NOT NULL,
    start_date       DATE             NOT NULL,
    end_date         DATE             NOT NULL,
    monthly_rental   DECIMAL(19,4)    NOT NULL CONSTRAINT ck_lease_rental CHECK (monthly_rental >= 0),
    deposit          DECIMAL(19,4)    NULL,
    escalation       NVARCHAR(300)    NULL,              -- e.g. 5% a year from the second year
    fund_code        NVARCHAR(30)     NOT NULL CONSTRAINT fk_lease_fund REFERENCES org.fund (code),
    org_unit_id      BIGINT           NOT NULL CONSTRAINT fk_lease_unit REFERENCES org.org_unit (id),
    status           NVARCHAR(12)     NOT NULL CONSTRAINT ck_lease_status CHECK (status IN ('ACTIVE', 'TERMINATED')),
    terminated_on    DATE             NULL,
    remarks          NVARCHAR(1000)   NULL,
    created_by       BIGINT           NOT NULL CONSTRAINT fk_lease_creator REFERENCES iam.fas_user (id),
    created_at       DATETIME2(3)     NOT NULL,
    row_version      BIGINT           NOT NULL,
    CONSTRAINT ck_lease_dates CHECK (end_date >= start_date)
);
CREATE UNIQUE INDEX uq_lease_contract ON fa.lease (contract_no);
