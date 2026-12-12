-- Increment 59: the three reports of PCSO's set that had no data in the system (increment 49 §1): gate passes, the
-- PS-DBM Certificate of Non-Availability of Stock and the contract-of-service letter of undertaking.

-- Property taken out of PCSO's premises on a gate pass (GAM Vol. I ch. 10 safekeeping of property): who carries it out,
-- why, and when it is expected back. The item stays with its accountable officer; the pass is closed when it returns.
CREATE TABLE fa.gate_pass (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_gate_pass PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_gate_pass_public UNIQUE,
    pass_no         NVARCHAR(50)     NOT NULL CONSTRAINT uq_gate_pass_no UNIQUE,
    number_allocation_id UNIQUEIDENTIFIER NULL,
    asset_id        BIGINT           NOT NULL CONSTRAINT fk_gate_pass_asset REFERENCES fa.asset (id),
    released_on     DATE             NOT NULL,
    carried_by      NVARCHAR(300)    NOT NULL,
    purpose         NVARCHAR(1000)   NOT NULL,
    expected_back   DATE             NULL,           -- null: not coming back on this pass (e.g. a transfer to another office)
    returned_on     DATE             NULL,
    remarks         NVARCHAR(1000)   NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_gate_pass_status CHECK (status IN ('RELEASED', 'RETURNED')),
    created_by      BIGINT           NOT NULL CONSTRAINT fk_gate_pass_creator REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    returned_by     BIGINT           NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_gate_pass_dates CHECK ((expected_back IS NULL OR expected_back >= released_on)
        AND (returned_on IS NULL OR returned_on >= released_on)),
    CONSTRAINT ck_gate_pass_returned CHECK ((status = 'RETURNED' AND returned_on IS NOT NULL) OR (status = 'RELEASED' AND returned_on IS NULL))
);
CREATE UNIQUE INDEX uq_gate_pass_open ON fa.gate_pass (asset_id) WHERE status = 'RELEASED';
CREATE INDEX ix_gate_pass_released ON fa.gate_pass (released_on);

-- the property card shows the item going out and coming back
ALTER TABLE fa.asset_event DROP CONSTRAINT ck_aevent_type;
ALTER TABLE fa.asset_event ADD CONSTRAINT ck_aevent_type CHECK (event_type IN
    ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED',
     'IMPAIRED', 'TAGGED', 'COUNTED', 'REPAIR', 'IMPROVED', 'RECLASSIFIED', 'LIFE_ENDED', 'LOSS_REPORTED', 'RELIEF', 'GATE_PASS'));

-- A Certificate of Non-Availability of Stock received from the Procurement Service - DBM for common-use supplies
-- requested by Agency Procurement Request (APR): it lets PCSO buy those PR items through another mode of procurement
-- (RA 12009 and its IRR). PCSO records the certificate it received; the numbers are PS-DBM's.
CREATE TABLE procurement.cnas (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cnas PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_cnas_public UNIQUE,
    cnas_no         NVARCHAR(50)     NOT NULL CONSTRAINT uq_cnas_no UNIQUE,
    issued_on       DATE             NOT NULL,
    apr_no          NVARCHAR(50)     NOT NULL,
    apr_date        DATE             NOT NULL,
    pr_id           BIGINT           NOT NULL CONSTRAINT fk_cnas_pr REFERENCES procurement.purchase_request (id),
    certified_by    NVARCHAR(300)    NULL,           -- the PS-DBM officer who signed it
    remarks         NVARCHAR(1000)   NULL,
    created_by      BIGINT           NOT NULL CONSTRAINT fk_cnas_creator REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_cnas_dates CHECK (issued_on >= apr_date)
);
CREATE INDEX ix_cnas_pr ON procurement.cnas (pr_id);

CREATE TABLE procurement.cnas_line (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_cnas_line PRIMARY KEY,
    cnas_id         BIGINT           NOT NULL CONSTRAINT fk_cnasl_cnas REFERENCES procurement.cnas (id),
    line_no         INT              NOT NULL,
    pr_line_id      BIGINT           NOT NULL CONSTRAINT fk_cnasl_prl REFERENCES procurement.pr_line (id),
    quantity        DECIMAL(19,4)    NOT NULL CONSTRAINT ck_cnasl_qty CHECK (quantity > 0),
    remarks         NVARCHAR(300)    NOT NULL,       -- as PS-DBM wrote it, e.g. "Not available"
    CONSTRAINT uq_cnasl_line UNIQUE (cnas_id, line_no),
    CONSTRAINT uq_cnasl_prl UNIQUE (cnas_id, pr_line_id)
);

-- How an employee is engaged. Contract-of-service and job-order workers are not plantilla employees, so they are not
-- regular accountable officers: property issued to them is covered by a letter of undertaking (COA Circular 2022-004).
ALTER TABLE ar.employee ADD employment_type NVARCHAR(20) NOT NULL CONSTRAINT df_emp_employment_type DEFAULT 'PLANTILLA'
    CONSTRAINT ck_emp_employment_type CHECK (employment_type IN ('PLANTILLA', 'CONTRACT_OF_SERVICE', 'JOB_ORDER'));
GO

-- Published read view of the users for the user master list (operations reads identity only through views, D §1).
-- No credentials are kept: Entra ID authenticates, and its multi-factor settings stay in Entra ID.
CREATE VIEW iam.v_user_master AS
SELECT u.id, u.display_name, u.email, u.upn, u.status, u.account_type, u.created_at, u.last_login_at FROM iam.fas_user u;
GO

CREATE VIEW iam.v_user_role AS
SELECT g.user_id, r.name AS role_name, g.org_unit_id, g.status, g.valid_from, g.valid_to
FROM iam.role_grant g JOIN iam.role r ON r.id = g.role_id;
GO
