-- Error and transaction logs (TOR 27.4.2, 27.4.4, 27.4.5, 27.5.5), the third and second of the three logs; the
-- business audit log (aud.audit_event) is the first. Security events (failed sign-ins, denials, throttling,
-- unmask attempts) go to the audit log with the alert flag.
CREATE SCHEMA ops;
GO

-- TOR 27.4.4: timestamp, severity, code, message, source, stack trace, affected resource, environment, user/session.
-- TOR 27.5.5: the error type, affected component and the action taken. Administrators acknowledge and resolve them.
CREATE TABLE ops.error_log (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_error_log PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_error_log_public UNIQUE,
    occurred_at       DATETIME2(3)     NOT NULL,          -- UTC
    severity          NVARCHAR(10)     NOT NULL CONSTRAINT ck_error_severity CHECK (severity IN ('WARNING', 'ERROR', 'CRITICAL')),
    error_code        NVARCHAR(60)     NOT NULL,
    error_type        NVARCHAR(200)    NULL,              -- exception class
    message           NVARCHAR(2000)   NOT NULL,
    source            NVARCHAR(300)    NOT NULL,          -- component: handler method or background job
    stack_trace       NVARCHAR(MAX)    NULL,
    affected_resource NVARCHAR(500)    NULL,              -- e.g. POST /api/v1/ap/vouchers/{id}/approve
    environment       NVARCHAR(500)    NOT NULL,          -- application version, host, profiles, Java
    correlation_id    NVARCHAR(64)     NULL,
    user_id           BIGINT           NULL,
    user_name         NVARCHAR(200)    NULL,
    session_ref       NVARCHAR(24)     NULL,              -- one-way hash, never the session id
    client_ip         NVARCHAR(45)     NULL,
    action_taken      NVARCHAR(500)    NOT NULL,
    status            NVARCHAR(12)     NOT NULL CONSTRAINT ck_error_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    handled_by        BIGINT           NULL CONSTRAINT fk_error_handled_by REFERENCES iam.fas_user (id),
    handled_at        DATETIME2(3)     NULL,
    resolution        NVARCHAR(1000)   NULL,
    row_version       BIGINT           NOT NULL
);
CREATE INDEX ix_error_log_time ON ops.error_log (occurred_at);
CREATE INDEX ix_error_log_status ON ops.error_log (status, occurred_at);
GO

-- TOR 27.4.5: transaction ID, timestamp, user, affected data, details, status, source, destination, error, duration and
-- size. One row per state-changing API call; request and response bodies are never kept.
CREATE TABLE ops.transaction_log (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_transaction_log PRIMARY KEY,
    transaction_id   NVARCHAR(64)     NOT NULL,           -- the correlation ID, also in the audit and error logs
    started_at       DATETIME2(3)     NOT NULL,           -- UTC
    user_id          BIGINT           NULL,
    user_name        NVARCHAR(200)    NULL,
    client_ip        NVARCHAR(45)     NULL,               -- source
    user_agent       NVARCHAR(400)    NULL,
    session_ref      NVARCHAR(24)     NULL,
    method           NVARCHAR(10)     NOT NULL,
    path             NVARCHAR(500)    NOT NULL,           -- destination
    operation        NVARCHAR(200)    NULL,               -- e.g. VoucherController.approve
    affected_data    NVARCHAR(500)    NULL,               -- route and its identifiers
    http_status      INT              NOT NULL,
    status           NVARCHAR(10)     NOT NULL CONSTRAINT ck_txlog_status CHECK (status IN ('SUCCESS', 'REJECTED', 'FAILED')),
    error_code       NVARCHAR(60)     NULL,
    duration_ms      INT              NOT NULL,
    request_bytes    BIGINT           NOT NULL,
    response_bytes   BIGINT           NOT NULL
);
CREATE INDEX ix_txlog_time ON ops.transaction_log (started_at);
CREATE INDEX ix_txlog_user ON ops.transaction_log (user_id, started_at);
CREATE INDEX ix_txlog_tx ON ops.transaction_log (transaction_id);
GO

-- Append-only, like the audit log. Purging after the retention period is a DBA task under the deploy principal (CL-085).
CREATE TRIGGER ops.trg_transaction_log_append_only ON ops.transaction_log
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    THROW 51000, 'ops.transaction_log is append-only', 1;
END;
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('ops:log:read', 'operations', N'View the error and transaction logs'),
    ('ops:error:manage', 'operations', N'Acknowledge and resolve errors; receives error alerts'),
    ('iam:security:alert', 'identity', N'Receives security alerts (repeated failed sign-ins or denials, throttling, unauthorized unmask attempts)'),
    ('sup:bank:unmask', 'suppliers', N'Reveal a supplier''s full bank account number (audited)'),
    ('cash:bank:unmask', 'cashmanagement', N'Reveal the full number of a PCSO bank account (audited)');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'SYSTEM_ADMIN', N'System Administrator', N'Watches the error and transaction logs and handles errors. No financial, configuration or user rights.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('SYSTEM_ADMIN', 'ops:log:read'), ('SYSTEM_ADMIN', 'ops:error:manage'),
    ('SECURITY_ADMIN', 'ops:log:read'), ('SECURITY_ADMIN', 'iam:security:alert'),
    ('AUDITOR', 'ops:log:read'),
    ('TREASURER', 'cash:bank:unmask'), ('TREASURER', 'sup:bank:unmask')
) AS m (role_code, p) ON r.code = m.role_code;
-- the treasurer, who reveals supplier bank numbers for payment, sees the supplier master
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'sup:supplier:read' FROM iam.role r WHERE r.code = 'TREASURER'
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'sup:supplier:read');
