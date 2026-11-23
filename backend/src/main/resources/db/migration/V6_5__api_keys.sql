-- API keys for system clients (TOR 27.3.3). A system client is a service account: a FAS user that never signs in
-- interactively and holds roles through the same approved grants as people. Its keys are shown once, stored only as
-- a SHA-256 hash with a short public prefix for lookup, expire, and can be revoked at any time.
ALTER TABLE iam.fas_user ADD account_type NVARCHAR(10) NOT NULL
    CONSTRAINT df_fas_user_account_type DEFAULT 'USER'
    CONSTRAINT ck_fas_user_account_type CHECK (account_type IN ('USER', 'SERVICE'));
GO

CREATE TABLE iam.api_key (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_api_key PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_api_key_public UNIQUE,
    user_id       BIGINT           NOT NULL CONSTRAINT fk_api_key_user REFERENCES iam.fas_user (id),
    name          NVARCHAR(100)    NOT NULL,
    key_prefix    NVARCHAR(20)     NOT NULL CONSTRAINT uq_api_key_prefix UNIQUE,
    key_hash      BINARY(32)       NOT NULL,
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_api_key_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_by    BIGINT           NOT NULL,
    created_at    DATETIME2(3)     NOT NULL,
    expires_at    DATETIME2(3)     NOT NULL,
    last_used_at  DATETIME2(3)     NULL,
    revoked_by    BIGINT           NULL,
    revoked_at    DATETIME2(3)     NULL,
    revoke_reason NVARCHAR(500)    NULL,
    row_version   BIGINT           NOT NULL,
    CONSTRAINT ck_api_key_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_api_key_user ON iam.api_key (user_id, status);

INSERT INTO iam.permission (code, module, description) VALUES
    ('iam:apikey:manage', 'identity', N'Register system clients and issue, rotate and revoke their API keys');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'iam:apikey:manage' FROM iam.role r WHERE r.code = 'SECURITY_ADMIN';
