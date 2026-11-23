-- Records retention (MP 19-06; TOR 27.4): records are kept at least ten years and never deleted automatically; from
-- year eleven they may be offloaded to archive storage, except records under a legal hold. A hold names the record
-- (or a whole kind of record) and the authority for it, and is released only with a reason.
CREATE TABLE ops.legal_hold (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_legal_hold PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_legal_hold_public UNIQUE,
    record_family  NVARCHAR(40)     NOT NULL,
    record_ref     NVARCHAR(100)    NULL,          -- null: every record of the family
    reason         NVARCHAR(1000)   NOT NULL,
    authority      NVARCHAR(300)    NOT NULL,      -- e.g. a COA notice, a court order, a Legal memorandum
    placed_by      BIGINT           NOT NULL,
    placed_at      DATETIME2(3)     NOT NULL,
    released_by    BIGINT           NULL,
    released_at    DATETIME2(3)     NULL,
    release_reason NVARCHAR(1000)   NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT ck_legal_hold_release CHECK ((released_at IS NULL AND released_by IS NULL) OR (released_at IS NOT NULL AND released_by IS NOT NULL
        AND release_reason IS NOT NULL)),
    CONSTRAINT ck_legal_hold_sod CHECK (released_by IS NULL OR released_by <> placed_by)
);
CREATE INDEX ix_legal_hold_family ON ops.legal_hold (record_family, released_at);

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ops.retention-years', N'Years every financial record is kept before it may be offloaded to archive storage (MP 19-06: at least 10)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);

INSERT INTO iam.permission (code, module, description) VALUES
    ('ops:retention:read', 'operations', N'View the records retention schedule and legal holds'),
    ('ops:retention:hold', 'operations', N'Place and release legal holds on records');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('SYSTEM_ADMIN', 'ops:retention:read'), ('SYSTEM_ADMIN', 'ops:retention:hold'), ('AUDITOR', 'ops:retention:read'),
    ('CHIEF_ACCOUNTANT', 'ops:retention:read'), ('CHIEF_ACCOUNTANT', 'ops:retention:hold')) m (code, p) ON m.code = r.code;
