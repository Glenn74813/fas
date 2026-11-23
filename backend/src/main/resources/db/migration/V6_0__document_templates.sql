-- Document templates (TOR 1.22): the forms, letters and slips the system prints, as PCSO's approved, versioned templates.
-- A new version is proposed by one person and approved by another; approving it supersedes the one in use, and every
-- version stays on record. No template is seeded: the formats are PCSO's (COA-prescribed forms where they apply).
CREATE TABLE doc.template_version (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_template_version PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_template_version_public UNIQUE,
    document_type   NVARCHAR(40)     NOT NULL,
    version_no      INT              NOT NULL,
    name            NVARCHAR(200)    NOT NULL,
    body            NVARCHAR(MAX)    NOT NULL,
    change_note     NVARCHAR(1000)   NOT NULL,
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_tv_status CHECK (status IN ('PENDING', 'APPROVED', 'SUPERSEDED', 'REJECTED')),
    prepared_by     BIGINT           NOT NULL,
    prepared_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(500)    NULL,
    CONSTRAINT uq_tv_version UNIQUE (document_type, version_no)
);
CREATE UNIQUE INDEX uq_tv_approved ON doc.template_version (document_type) WHERE status = 'APPROVED';
CREATE UNIQUE INDEX uq_tv_pending ON doc.template_version (document_type) WHERE status = 'PENDING';

-- Every print, so originals and reprints can be told apart and audited (MP 10.4).
CREATE TABLE doc.print_log (
    id                  BIGINT IDENTITY NOT NULL CONSTRAINT pk_print_log PRIMARY KEY,
    document_type       NVARCHAR(40)    NOT NULL,
    document_ref        NVARCHAR(400)   NOT NULL,
    template_version_id BIGINT          NOT NULL CONSTRAINT fk_pl_template REFERENCES doc.template_version (id),
    copy_no             INT             NOT NULL,
    printed_by          BIGINT          NOT NULL,
    printed_at          DATETIME2(3)    NOT NULL
);
CREATE INDEX ix_print_log_doc ON doc.print_log (document_type, document_ref);

INSERT INTO iam.permission (code, module, description) VALUES
    ('doc:template:read', 'documents', N'View document templates and their versions'),
    ('doc:template:manage', 'documents', N'Propose new versions of document templates'),
    ('doc:template:approve', 'documents', N'Approve document template versions proposed by someone else');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r
JOIN (VALUES ('CONFIG_MAKER', 'doc:template:read'), ('CONFIG_MAKER', 'doc:template:manage'),
             ('CONFIG_APPROVER', 'doc:template:read'), ('CONFIG_APPROVER', 'doc:template:approve'),
             ('AUDITOR', 'doc:template:read')) AS p (role_code, code)
  ON p.role_code = r.code;

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'DOC_TEMPLATE', N'Document template', N'New version of a printed form, letter or slip', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V6_0',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'DOC_TEMPLATE';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Template approval', 'doc:template:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'DOC_TEMPLATE' AND v.version_no = 1;
