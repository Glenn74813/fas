-- Identity references and application RBAC (MP §3.4, F §2-§4). No credentials are stored: Entra ID authenticates.

CREATE TABLE iam.fas_user (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_fas_user PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fas_user_public UNIQUE,
    entra_oid     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_fas_user_oid UNIQUE,
    upn           NVARCHAR(256)    NULL,
    display_name  NVARCHAR(200)    NULL,
    email         NVARCHAR(256)    NULL,
    status        NVARCHAR(12)     NOT NULL CONSTRAINT ck_fas_user_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at    DATETIME2(3)     NOT NULL,
    last_login_at DATETIME2(3)     NULL,
    row_version   BIGINT           NOT NULL
);

CREATE TABLE iam.permission (
    code        NVARCHAR(100) NOT NULL CONSTRAINT pk_permission PRIMARY KEY,
    module      NVARCHAR(40)  NOT NULL,
    description NVARCHAR(400) NOT NULL
);

CREATE TABLE iam.role (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_role PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_role_public UNIQUE,
    code        NVARCHAR(60)     NOT NULL CONSTRAINT uq_role_code UNIQUE,
    name        NVARCHAR(200)    NOT NULL,
    description NVARCHAR(1000)   NULL,
    active      BIT              NOT NULL,
    row_version BIGINT           NOT NULL
);

CREATE TABLE iam.role_permission (
    role_id         BIGINT        NOT NULL CONSTRAINT fk_rp_role REFERENCES iam.role (id),
    permission_code NVARCHAR(100) NOT NULL CONSTRAINT fk_rp_permission REFERENCES iam.permission (code),
    CONSTRAINT pk_role_permission PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE iam.role_grant (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_role_grant PRIMARY KEY,
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_role_grant_public UNIQUE,
    user_id             BIGINT           NOT NULL CONSTRAINT fk_rg_user REFERENCES iam.fas_user (id),
    role_id             BIGINT           NOT NULL CONSTRAINT fk_rg_role REFERENCES iam.role (id),
    org_unit_id         BIGINT           NULL CONSTRAINT fk_rg_org_unit REFERENCES org.org_unit (id),
    include_descendants BIT              NOT NULL,
    fund_code           NVARCHAR(30)     NULL CONSTRAINT fk_rg_fund REFERENCES org.fund (code),
    valid_from          DATE             NOT NULL,
    valid_to            DATE             NULL,
    status              NVARCHAR(20)     NOT NULL
        CONSTRAINT ck_rg_status CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'REJECTED', 'REVOKED')),
    requested_by        BIGINT           NULL CONSTRAINT fk_rg_requested_by REFERENCES iam.fas_user (id),
    requested_at        DATETIME2(3)     NOT NULL,
    request_reason      NVARCHAR(1000)   NOT NULL,
    decided_by          BIGINT           NULL CONSTRAINT fk_rg_decided_by REFERENCES iam.fas_user (id),
    decided_at          DATETIME2(3)     NULL,
    decision_reason     NVARCHAR(1000)   NULL,
    row_version         BIGINT           NOT NULL,
    CONSTRAINT ck_rg_period CHECK (valid_to IS NULL OR valid_to >= valid_from),
    -- Database backstop for SOD-01 and SOD-08: the application checks these first and reports them clearly.
    CONSTRAINT ck_rg_sod01_not_requester CHECK (decided_by IS NULL OR requested_by IS NULL OR decided_by <> requested_by),
    CONSTRAINT ck_rg_sod08_not_self CHECK (decided_by IS NULL OR decided_by <> user_id),
    CONSTRAINT ck_rg_descendants_need_unit CHECK (include_descendants = 0 OR org_unit_id IS NOT NULL)
);
CREATE INDEX ix_rg_user_status ON iam.role_grant (user_id, status) INCLUDE (role_id, valid_from, valid_to);
CREATE INDEX ix_rg_status ON iam.role_grant (status, requested_at);

CREATE TABLE iam.sod_conflict (
    id          BIGINT IDENTITY NOT NULL CONSTRAINT pk_sod_conflict PRIMARY KEY,
    rule_code   NVARCHAR(20)    NOT NULL,
    role_a_id   BIGINT          NOT NULL CONSTRAINT fk_sod_a REFERENCES iam.role (id),
    role_b_id   BIGINT          NOT NULL CONSTRAINT fk_sod_b REFERENCES iam.role (id),
    description NVARCHAR(500)   NOT NULL,
    CONSTRAINT ck_sod_ordered CHECK (role_a_id < role_b_id),
    CONSTRAINT uq_sod_pair UNIQUE (role_a_id, role_b_id)
);
GO

-- Permissions for the Phase 1 modules. Later modules add theirs in their own migrations.
INSERT INTO iam.permission (code, module, description) VALUES
    ('aud:audit:read', 'audit', N'Search the business audit log'),
    ('aud:audit:verify', 'audit', N'Verify the audit hash chain'),
    ('iam:user:read', 'identity', N'List FAS users'),
    ('iam:user:manage', 'identity', N'Register, disable and re-enable users'),
    ('iam:role:read', 'identity', N'View roles and their permissions'),
    ('iam:grant:read', 'identity', N'View role grants and pending requests'),
    ('iam:grant:request', 'identity', N'Request a role grant for a user'),
    ('iam:grant:approve', 'identity', N'Approve or reject role grant requests'),
    ('iam:grant:revoke', 'identity', N'Revoke active role grants'),
    ('org:unit:read', 'organization', N'View the organization structure and funds'),
    ('org:unit:manage', 'organization', N'Create, change and close org units'),
    ('cfg:config:read', 'systemconfiguration', N'View configuration keys and versions'),
    ('cfg:config:define', 'systemconfiguration', N'Define new configuration keys'),
    ('cfg:config:propose', 'systemconfiguration', N'Propose configuration values'),
    ('cfg:config:approve', 'systemconfiguration', N'Approve or reject proposed configuration values'),
    ('cfg:numbering:read', 'systemconfiguration', N'View numbering series and continuity reports'),
    ('cfg:numbering:manage', 'systemconfiguration', N'Create numbering series');

-- Baseline role templates (F §3, PROP). PCSO confirms the final catalogue and assignments (CL-008).
-- No role combines making and approving the same kind of change.
INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'SECURITY_ADMIN', N'Security Administrator', N'Manages users and role grants. No financial or configuration rights.', 1, 0),
    (NEWID(), 'AUDITOR', N'Internal/COA Auditor (read-only)', N'Reads audit log, access and configuration. Cannot change anything.', 1, 0),
    (NEWID(), 'ORG_STRUCTURE_ADMIN', N'Organization Structure Administrator', N'Maintains the effective-dated org structure.', 1, 0),
    (NEWID(), 'CONFIG_MAKER', N'Configuration Maker', N'Defines settings, proposes values, creates numbering series.', 1, 0),
    (NEWID(), 'CONFIG_APPROVER', N'Configuration Approver', N'Approves or rejects proposed configuration values.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r JOIN (VALUES
    ('SECURITY_ADMIN', 'iam:user:read'), ('SECURITY_ADMIN', 'iam:user:manage'), ('SECURITY_ADMIN', 'iam:role:read'),
    ('SECURITY_ADMIN', 'iam:grant:read'), ('SECURITY_ADMIN', 'iam:grant:request'), ('SECURITY_ADMIN', 'iam:grant:approve'),
    ('SECURITY_ADMIN', 'iam:grant:revoke'), ('SECURITY_ADMIN', 'org:unit:read'),
    ('AUDITOR', 'aud:audit:read'), ('AUDITOR', 'aud:audit:verify'), ('AUDITOR', 'iam:user:read'), ('AUDITOR', 'iam:role:read'),
    ('AUDITOR', 'iam:grant:read'), ('AUDITOR', 'org:unit:read'), ('AUDITOR', 'cfg:config:read'), ('AUDITOR', 'cfg:numbering:read'),
    ('ORG_STRUCTURE_ADMIN', 'org:unit:read'), ('ORG_STRUCTURE_ADMIN', 'org:unit:manage'),
    ('CONFIG_MAKER', 'cfg:config:read'), ('CONFIG_MAKER', 'cfg:config:define'), ('CONFIG_MAKER', 'cfg:config:propose'),
    ('CONFIG_MAKER', 'cfg:numbering:read'), ('CONFIG_MAKER', 'cfg:numbering:manage'), ('CONFIG_MAKER', 'org:unit:read'),
    ('CONFIG_APPROVER', 'cfg:config:read'), ('CONFIG_APPROVER', 'cfg:config:approve'), ('CONFIG_APPROVER', 'cfg:numbering:read'),
    ('CONFIG_APPROVER', 'org:unit:read')
) AS m (role_code, permission_code) ON r.code = m.role_code
JOIN iam.permission p ON p.code = m.permission_code;

-- SOD-06: the maker and approver of configuration changes must be different people.
INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06',
       CASE WHEN a.id < b.id THEN a.id ELSE b.id END,
       CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Configuration Maker and Configuration Approver cannot be held by the same person'
FROM iam.role a, iam.role b WHERE a.code = 'CONFIG_MAKER' AND b.code = 'CONFIG_APPROVER';
