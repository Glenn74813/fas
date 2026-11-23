-- Configurable approval workflow (TOR 1.17, 1.18, 2.1.17, 8.1, 27.5.10; MP §15; C §5).

CREATE SCHEMA wf;
GO

CREATE TABLE wf.workflow_definition (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_definition PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_definition_public UNIQUE,
    document_type NVARCHAR(60)     NOT NULL CONSTRAINT uq_wf_definition_type UNIQUE,
    name          NVARCHAR(200)    NOT NULL,
    description   NVARCHAR(1000)   NULL,
    row_version   BIGINT           NOT NULL
);

CREATE TABLE wf.workflow_version (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_version PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_version_public UNIQUE,
    definition_id   BIGINT           NOT NULL CONSTRAINT fk_wfv_definition REFERENCES wf.workflow_definition (id),
    version_no      INT              NOT NULL,
    effective_from  DATE             NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_wfv_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    proposed_by     BIGINT           NULL,     -- NULL only for migration-seeded baseline versions
    proposed_at     DATETIME2(3)     NOT NULL,
    proposal_reason NVARCHAR(1000)   NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT uq_wfv_number UNIQUE (definition_id, version_no),
    CONSTRAINT ck_wfv_sod06 CHECK (decided_by IS NULL OR proposed_by IS NULL OR decided_by <> proposed_by)
);

CREATE TABLE wf.workflow_step (
    id                    BIGINT IDENTITY NOT NULL CONSTRAINT pk_wf_step PRIMARY KEY,
    version_id            BIGINT          NOT NULL CONSTRAINT fk_wfs_version REFERENCES wf.workflow_version (id),
    step_no               INT             NOT NULL CONSTRAINT ck_wfs_step_no CHECK (step_no BETWEEN 1 AND 10),
    name                  NVARCHAR(200)   NOT NULL,
    approver_permission   NVARCHAR(100)   NOT NULL CONSTRAINT fk_wfs_permission REFERENCES iam.permission (code),
    min_amount            DECIMAL(19,4)   NULL CONSTRAINT ck_wfs_min_amount CHECK (min_amount IS NULL OR min_amount >= 0),
    fund_code             NVARCHAR(30)    NULL CONSTRAINT fk_wfs_fund REFERENCES org.fund (code),
    sla_hours             INT             NULL CONSTRAINT ck_wfs_sla CHECK (sla_hours IS NULL OR sla_hours BETWEEN 1 AND 2160),
    escalation_permission NVARCHAR(100)   NULL CONSTRAINT fk_wfs_escalation REFERENCES iam.permission (code),
    CONSTRAINT uq_wfs_step UNIQUE (version_id, step_no)
);

CREATE TABLE wf.workflow_instance (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_instance PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_instance_public UNIQUE,
    definition_id     BIGINT           NOT NULL CONSTRAINT fk_wfi_definition REFERENCES wf.workflow_definition (id),
    version_id        BIGINT           NOT NULL CONSTRAINT fk_wfi_version REFERENCES wf.workflow_version (id),
    document_type     NVARCHAR(60)     NOT NULL,
    document_ref      NVARCHAR(100)    NOT NULL,
    summary           NVARCHAR(500)    NOT NULL,
    amount            DECIMAL(19,4)    NULL,
    currency          NCHAR(3)         NULL,
    fund_code         NVARCHAR(30)     NULL,
    org_unit_id       BIGINT           NULL CONSTRAINT fk_wfi_org_unit REFERENCES org.org_unit (id),
    initiator_user_id BIGINT           NOT NULL CONSTRAINT fk_wfi_initiator REFERENCES iam.fas_user (id),
    excluded_user_ids NVARCHAR(400)    NOT NULL,
    planned_steps     NVARCHAR(100)    NOT NULL,
    current_step_no   INT              NULL,
    status            NVARCHAR(20)     NOT NULL
        CONSTRAINT ck_wfi_status CHECK (status IN ('IN_PROGRESS', 'APPROVED', 'REJECTED', 'RETURNED', 'CANCELLED')),
    outcome_reason    NVARCHAR(1000)   NULL,
    started_at        DATETIME2(3)     NOT NULL,
    completed_at      DATETIME2(3)     NULL,
    row_version       BIGINT           NOT NULL
);
-- At most one running approval per document.
CREATE UNIQUE INDEX uq_wfi_running_document ON wf.workflow_instance (document_type, document_ref) WHERE status = 'IN_PROGRESS';
CREATE INDEX ix_wfi_document ON wf.workflow_instance (document_type, document_ref, started_at);
CREATE INDEX ix_wfi_initiator ON wf.workflow_instance (initiator_user_id, started_at);

CREATE TABLE wf.approval_task (
    id                    BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_task PRIMARY KEY,
    public_id             UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_task_public UNIQUE,
    instance_id           BIGINT           NOT NULL CONSTRAINT fk_wft_instance REFERENCES wf.workflow_instance (id),
    step_no               INT              NOT NULL,
    step_name             NVARCHAR(200)    NOT NULL,
    approver_permission   NVARCHAR(100)    NOT NULL,
    escalation_permission NVARCHAR(100)    NULL,
    assigned_user_id      BIGINT           NULL CONSTRAINT fk_wft_assigned REFERENCES iam.fas_user (id),
    status                NVARCHAR(20)     NOT NULL
        CONSTRAINT ck_wft_status CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED', 'RETURNED', 'CANCELLED')),
    opened_at             DATETIME2(3)     NOT NULL,
    due_at                DATETIME2(3)     NULL,
    escalated_at          DATETIME2(3)     NULL,
    acted_by              BIGINT           NULL CONSTRAINT fk_wft_acted_by REFERENCES iam.fas_user (id),
    acted_for             BIGINT           NULL CONSTRAINT fk_wft_acted_for REFERENCES iam.fas_user (id),
    acted_at              DATETIME2(3)     NULL,
    comment               NVARCHAR(1000)   NULL,
    row_version           BIGINT           NOT NULL,
    CONSTRAINT uq_wft_step UNIQUE (instance_id, step_no),
    CONSTRAINT ck_wft_delegate_differs CHECK (acted_for IS NULL OR acted_for <> acted_by)
);
CREATE INDEX ix_wft_open ON wf.approval_task (status, opened_at) INCLUDE (instance_id, approver_permission);
CREATE INDEX ix_wft_due ON wf.approval_task (status, due_at) WHERE escalated_at IS NULL;

CREATE TABLE wf.delegation (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_delegation PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_delegation_public UNIQUE,
    delegator_user_id BIGINT           NOT NULL CONSTRAINT fk_wfd_delegator REFERENCES iam.fas_user (id),
    delegate_user_id  BIGINT           NOT NULL CONSTRAINT fk_wfd_delegate REFERENCES iam.fas_user (id),
    document_type     NVARCHAR(60)     NULL,
    valid_from        DATE             NOT NULL,
    valid_to          DATE             NOT NULL,
    reason            NVARCHAR(1000)   NOT NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_wfd_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_by        BIGINT           NOT NULL,
    created_at        DATETIME2(3)     NOT NULL,
    revoked_at        DATETIME2(3)     NULL,
    row_version       BIGINT           NOT NULL,
    CONSTRAINT ck_wfd_not_self CHECK (delegator_user_id <> delegate_user_id),
    CONSTRAINT ck_wfd_period CHECK (valid_to >= valid_from)
);
CREATE INDEX ix_wfd_delegate ON wf.delegation (delegate_user_id, status, valid_from, valid_to);
GO

-- Baseline definitions: one approval step each, reproducing the maker-checker the TOR requires. PCSO configures
-- further levels, amount bands, fund routing and SLAs through the definition screen (CL-016); none are assumed.
INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'IAM_ROLE_GRANT', N'Role grant', N'Access requests for FAS roles', 0),
    (NEWID(), 'CFG_CHANGE', N'Configuration change', N'Proposed values of effective-dated settings, including number formats', 0),
    (NEWID(), 'IMPORT_ORG_UNITS', N'Org unit upload', N'Bulk creation of organization units', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V1_5',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d;

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('IAM_ROLE_GRANT', N'Security Administrator approval', 'iam:grant:approve'),
             ('CFG_CHANGE', N'Configuration approval', 'cfg:config:approve'),
             ('IMPORT_ORG_UNITS', N'Org structure approval', 'org:unit:manage')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type;
