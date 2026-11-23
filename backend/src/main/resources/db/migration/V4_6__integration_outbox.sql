-- Transactional outbox for outbound integrations (C AD-02, H "Adapter pattern"): a message is written in the same
-- transaction as the business change that causes it, then delivered by the relay with retry, backoff and a
-- dead-letter state. Every delivery attempt is kept.
CREATE SCHEMA intg;
GO

CREATE TABLE intg.outbox_message (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_outbox PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_outbox_public UNIQUE,
    channel          NVARCHAR(30)     NOT NULL,
    message_type     NVARCHAR(60)     NOT NULL,
    source_module    NVARCHAR(40)     NOT NULL,
    source_ref       NVARCHAR(200)    NOT NULL,
    idempotency_key  NVARCHAR(200)    NOT NULL CONSTRAINT uq_outbox_idem UNIQUE,
    payload          NVARCHAR(MAX)    NOT NULL,
    payload_sha256   NVARCHAR(64)     NOT NULL,
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'SENDING', 'DELIVERED', 'HELD', 'DEAD')),
    attempts         INT              NOT NULL,
    next_attempt_at  DATETIME2(3)     NULL,
    claimed_at       DATETIME2(3)     NULL,
    last_error       NVARCHAR(2000)   NULL,
    created_at       DATETIME2(3)     NOT NULL,
    delivered_at     DATETIME2(3)     NULL,
    updated_at       DATETIME2(3)     NOT NULL,
    row_version      BIGINT           NOT NULL
);
CREATE INDEX ix_outbox_due ON intg.outbox_message (status, next_attempt_at) INCLUDE (channel);
CREATE INDEX ix_outbox_source ON intg.outbox_message (source_module, source_ref);

CREATE TABLE intg.integration_attempt (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_intg_attempt PRIMARY KEY,
    message_id    BIGINT          NOT NULL CONSTRAINT fk_attempt_message REFERENCES intg.outbox_message (id),
    attempt_no    INT             NOT NULL,
    started_at    DATETIME2(3)    NOT NULL,
    finished_at   DATETIME2(3)    NOT NULL,
    outcome       NVARCHAR(10)    NOT NULL CONSTRAINT ck_attempt_outcome CHECK (outcome IN ('DELIVERED', 'RETRY', 'REJECTED', 'SKIPPED')),
    http_status   INT             NULL,
    detail        NVARCHAR(2000)  NULL,
    CONSTRAINT uq_attempt_no UNIQUE (message_id, attempt_no)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('intg:outbox:read', 'integration', N'View outbound integration messages, their delivery attempts and channels'),
    ('intg:outbox:admin', 'integration', N'Release held and dead-lettered integration messages for delivery; receives delivery alerts');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'INTEGRATION_ADMIN', N'Integration Administrator', N'Watches outbound integrations and releases held or failed messages. No financial rights.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('INTEGRATION_ADMIN', 'intg:outbox:read'), ('INTEGRATION_ADMIN', 'intg:outbox:admin'),
    ('AUDITOR', 'intg:outbox:read')
) AS m (role_code, p) ON r.code = m.role_code;

-- PCSO decides which events leave the FAS and to which approved channel; nothing is seeded.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('intg.event-subscriptions', N'Events sent to other PCSO systems: JSON list of {"event" (WORKFLOW_COMPLETED), "channel" (a configured webhook channel), "documentTypes" (optional list), "outcomes" (optional list)}', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
