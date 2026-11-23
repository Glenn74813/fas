-- Phase 2: financial statement framework (TOR 6.1-6.4; D §3 rpt). Statement layouts are data, approved before use.
-- No PCSO/COA format is seeded: the prescribed statements are CL-010.

CREATE SCHEMA rpt;
GO

CREATE TABLE rpt.statement (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_statement PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_statement_public UNIQUE,
    code        NVARCHAR(30)     NOT NULL CONSTRAINT uq_statement_code UNIQUE,
    name        NVARCHAR(200)    NOT NULL,
    basis       NVARCHAR(10)     NOT NULL CONSTRAINT ck_statement_basis CHECK (basis IN ('BALANCE', 'ACTIVITY')),
    created_at  DATETIME2(3)     NOT NULL,
    row_version BIGINT           NOT NULL
);

-- Layout versions: a new layout takes effect from a date after approval; earlier statements keep their layout.
CREATE TABLE rpt.statement_version (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_statement_version PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_statement_version_public UNIQUE,
    statement_id   BIGINT           NOT NULL CONSTRAINT fk_sv_statement REFERENCES rpt.statement (id),
    effective_from DATE             NOT NULL,
    status         NVARCHAR(20)     NOT NULL CONSTRAINT ck_sv_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    lines_json     NVARCHAR(MAX)    NOT NULL,
    reason         NVARCHAR(1000)   NOT NULL,
    requested_by   BIGINT           NOT NULL CONSTRAINT fk_sv_requester REFERENCES iam.fas_user (id),
    requested_at   DATETIME2(3)     NOT NULL,
    decided_by     BIGINT           NULL,
    decided_at     DATETIME2(3)     NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_sv_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);
CREATE UNIQUE INDEX uq_sv_effective ON rpt.statement_version (statement_id, effective_from) WHERE status = 'APPROVED';
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('rpt:statement:manage', 'financialreporting', N'Propose financial statement layouts'),
    ('rpt:statement:approve', 'financialreporting', N'Approve financial statement layouts');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CHIEF_ACCOUNTANT', 'rpt:statement:manage'), ('CONTROLLER', 'rpt:statement:approve')
) AS m (role_code, p) ON r.code = m.role_code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'RPT_STATEMENT', N'Financial statement layout', N'New or changed financial statement layout', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_4',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'RPT_STATEMENT';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Controller approval', 'rpt:statement:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'RPT_STATEMENT' AND v.version_no = 1;
