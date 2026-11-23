-- Property completion (TOR 22.3.3, 22.4.11, 22.4.12, 22.4.17-18, 22.9.1(9)-(13), (17), (24)): impairment, property
-- tags, physical counts, repairs, and the link from employees to their FAS sign-in for self-service.

ALTER TABLE fa.asset ADD accumulated_impairment DECIMAL(19,4) NOT NULL CONSTRAINT df_asset_impairment DEFAULT 0;
GO
ALTER TABLE fa.asset DROP CONSTRAINT ck_asset_accum;
ALTER TABLE fa.asset ADD CONSTRAINT ck_asset_accum CHECK (accumulated_depreciation >= 0 AND accumulated_impairment >= 0
    AND accumulated_depreciation + accumulated_impairment <= acquisition_cost - residual_value);

ALTER TABLE fa.asset_event DROP CONSTRAINT ck_aevent_type;
ALTER TABLE fa.asset_event ADD CONSTRAINT ck_aevent_type CHECK (event_type IN
    ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED',
     'IMPAIRED', 'TAGGED', 'COUNTED', 'REPAIR'));
GO

-- Impairment (TOR 22.4.17-18): the loss is the carrying amount less the recoverable amount PCSO determines.
CREATE TABLE fa.impairment (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_impairment PRIMARY KEY,
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_impairment_public UNIQUE,
    asset_id            BIGINT           NOT NULL CONSTRAINT fk_imp_asset REFERENCES fa.asset (id),
    impairment_date     DATE             NOT NULL,
    carrying_amount     DECIMAL(19,4)    NOT NULL,       -- when requested; recomputed at approval
    recoverable_amount  DECIMAL(19,4)    NOT NULL CONSTRAINT ck_imp_recoverable CHECK (recoverable_amount >= 0),
    loss                DECIMAL(19,4)    NULL,           -- set at approval
    basis               NVARCHAR(1000)   NOT NULL,       -- appraisal, inspection report, indication of impairment
    status              NVARCHAR(10)     NOT NULL CONSTRAINT ck_imp_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id          UNIQUEIDENTIFIER NULL,
    prepared_by         BIGINT           NOT NULL CONSTRAINT fk_imp_preparer REFERENCES iam.fas_user (id),
    decided_by          BIGINT           NULL,
    decided_at          DATETIME2(3)     NULL,
    decision_reason     NVARCHAR(1000)   NULL,
    created_at          DATETIME2(3)     NOT NULL,
    row_version         BIGINT           NOT NULL,
    CONSTRAINT ck_imp_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);
CREATE UNIQUE INDEX uq_imp_open ON fa.impairment (asset_id) WHERE status = 'PENDING';

-- Property tags (TOR 22.4.11): one active tag per item; a damaged or lost tag is superseded by a new one.
CREATE TABLE fa.asset_tag (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_asset_tag PRIMARY KEY,
    asset_id       BIGINT          NOT NULL CONSTRAINT fk_tag_asset REFERENCES fa.asset (id),
    tag_code       NVARCHAR(80)    NOT NULL CONSTRAINT uq_tag_code UNIQUE,
    version_no     INT             NOT NULL,
    status         NVARCHAR(10)    NOT NULL CONSTRAINT ck_tag_status CHECK (status IN ('ACTIVE', 'SUPERSEDED')),
    reason         NVARCHAR(500)   NULL,
    created_at     DATETIME2(3)    NOT NULL,
    created_by     BIGINT          NOT NULL CONSTRAINT fk_tag_creator REFERENCES iam.fas_user (id),
    superseded_at  DATETIME2(3)    NULL,
    CONSTRAINT uq_tag_version UNIQUE (asset_id, version_no)
);
CREATE UNIQUE INDEX uq_tag_active ON fa.asset_tag (asset_id) WHERE status = 'ACTIVE';

-- Physical count of PPE or semi-expendables of one office and fund (RPCPPE, RPCSP; TOR 22.9.1(9), (10), (11), (17), (24)).
CREATE TABLE fa.physical_count (
    id                    BIGINT IDENTITY  NOT NULL CONSTRAINT pk_pcount PRIMARY KEY,
    public_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcount_public UNIQUE,
    doc_no                NVARCHAR(60)     NOT NULL CONSTRAINT uq_pcount_no UNIQUE,
    number_allocation_id  UNIQUEIDENTIFIER NOT NULL,
    kind                  NVARCHAR(16)     NOT NULL CONSTRAINT ck_pcount_kind CHECK (kind IN ('PPE', 'SEMI_EXPENDABLE')),
    fund_code             NVARCHAR(30)     NOT NULL CONSTRAINT fk_pcount_fund REFERENCES org.fund (code),
    org_unit_id           BIGINT           NOT NULL CONSTRAINT fk_pcount_unit REFERENCES org.org_unit (id),
    count_date            DATE             NOT NULL,
    committee             NVARCHAR(1000)   NULL,
    status                NVARCHAR(10)     NOT NULL CONSTRAINT ck_pcount_status CHECK (status IN ('OPEN', 'PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    prepared_by           BIGINT           NOT NULL CONSTRAINT fk_pcount_preparer REFERENCES iam.fas_user (id),
    decided_by            BIGINT           NULL,
    decided_at            DATETIME2(3)     NULL,
    decision_reason       NVARCHAR(1000)   NULL,
    created_at            DATETIME2(3)     NOT NULL,
    row_version           BIGINT           NOT NULL,
    CONSTRAINT ck_pcount_sod CHECK (decided_by IS NULL OR decided_by <> prepared_by)
);

CREATE TABLE fa.physical_count_line (
    id              BIGINT IDENTITY NOT NULL CONSTRAINT pk_pcount_line PRIMARY KEY,
    count_id        BIGINT          NOT NULL CONSTRAINT fk_pcl_count REFERENCES fa.physical_count (id),
    asset_id        BIGINT          NULL CONSTRAINT fk_pcl_asset REFERENCES fa.asset (id),
    expected        BIT             NOT NULL,        -- on the office's records when the count started
    result          NVARCHAR(16)    NOT NULL CONSTRAINT ck_pcl_result CHECK (result IN ('NOT_YET', 'FOUND', 'MISSING', 'FOUND_ELSEWHERE', 'UNKNOWN_TAG')),
    custodian_id    BIGINT          NULL,            -- per records, when the count started
    cost            DECIMAL(19,4)   NULL,
    scanned_code    NVARCHAR(80)    NULL,
    condition_found NVARCHAR(200)   NULL,
    location_found  NVARCHAR(300)   NULL,
    remarks         NVARCHAR(1000)  NULL,
    counted_at      DATETIME2(3)    NULL,
    counted_by      BIGINT          NULL
);
CREATE UNIQUE INDEX uq_pcl_asset ON fa.physical_count_line (count_id, asset_id) WHERE asset_id IS NOT NULL;

-- Repair and maintenance (MP-10.3-06; TOR 22.9.1(13)).
CREATE TABLE fa.repair (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_repair PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_repair_public UNIQUE,
    asset_id        BIGINT           NOT NULL CONSTRAINT fk_repair_asset REFERENCES fa.asset (id),
    sent_date       DATE             NOT NULL,
    repairer        NVARCHAR(300)    NOT NULL,
    supplier_id     BIGINT           NULL CONSTRAINT fk_repair_supplier REFERENCES sup.supplier (id),
    problem         NVARCHAR(1000)   NOT NULL,
    reference       NVARCHAR(100)    NULL,          -- job order, pre-repair inspection report
    estimated_cost  DECIMAL(19,4)    NULL CONSTRAINT ck_repair_est CHECK (estimated_cost IS NULL OR estimated_cost >= 0),
    actual_cost     DECIMAL(19,4)    NULL CONSTRAINT ck_repair_act CHECK (actual_cost IS NULL OR actual_cost >= 0),
    returned_date   DATE             NULL,
    outcome         NVARCHAR(14)     NULL CONSTRAINT ck_repair_outcome CHECK (outcome IS NULL OR outcome IN ('REPAIRED', 'BEYOND_REPAIR')),
    remarks         NVARCHAR(1000)   NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_repair_status CHECK (status IN ('OPEN', 'CLOSED')),
    created_by      BIGINT           NOT NULL CONSTRAINT fk_repair_creator REFERENCES iam.fas_user (id),
    created_at      DATETIME2(3)     NOT NULL,
    closed_by       BIGINT           NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_repair_dates CHECK (returned_date IS NULL OR returned_date >= sent_date)
);
CREATE UNIQUE INDEX uq_repair_open ON fa.repair (asset_id) WHERE status = 'OPEN';

-- Employees see their own accountabilities (TOR 22.3.3) once the employee record names their FAS sign-in.
ALTER TABLE ar.employee ADD fas_user_id BIGINT NULL CONSTRAINT fk_emp_user REFERENCES iam.fas_user (id);
GO
CREATE UNIQUE INDEX uq_emp_user ON ar.employee (fas_user_id) WHERE fas_user_id IS NOT NULL;

INSERT INTO iam.permission (code, module, description) VALUES
    ('fa:count:approve', 'fixedassets', N'Approve physical counts of property (RPCPPE, RPCSP)'),
    ('fa:impairment:prepare', 'fixedassets', N'Prepare impairment of PPE'),
    ('fa:impairment:approve', 'fixedassets', N'Approve and post impairment of PPE');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('PROPERTY_APPROVER', 'fa:count:approve'),
    ('ACCOUNTANT', 'fa:impairment:prepare'),
    ('CHIEF_ACCOUNTANT', 'fa:impairment:approve')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'FA_COUNT', N'Physical count of property', N'The result of a physical count of PPE or semi-expendables (RPCPPE, RPCSP)', 0),
    (NEWID(), 'FA_IMPAIRMENT', N'Impairment of PPE', N'An impairment loss on PPE (TOR 22.4.17-18)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V4_7',
       SYSUTCDATETIME(), N'Baseline: single independent approval until PCSO defines its signatories', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('FA_COUNT', 'FA_IMPAIRMENT');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('FA_COUNT', N'Property approval', 'fa:count:approve'),
             ('FA_IMPAIRMENT', N'Chief accountant approval', 'fa:impairment:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO settings, not seeded.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fa.tag-fields', N'Fields carried in each property tag''s 2D code besides the tag number: JSON list of PROPERTY_NO, DESCRIPTION, CLASS, SERIAL_NO, MODEL, FUND, OFFICE, ACQUISITION_DATE, ACQUISITION_COST, CUSTODIAN, LOCATION',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
