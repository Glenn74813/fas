-- Business audit log (MP §16.3, TOR 27.4.3): append-only, hash-chained (F §7).
-- seq is assigned under the chain-head lock, so it is gap-free; any gap or hash mismatch means tampering.

CREATE TABLE aud.audit_event (
    seq             BIGINT           NOT NULL CONSTRAINT pk_audit_event PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_audit_event_public UNIQUE,
    occurred_at     DATETIME2(3)     NOT NULL,          -- UTC
    actor_user_id   BIGINT           NULL,
    actor_oid       UNIQUEIDENTIFIER NULL,
    actor_name      NVARCHAR(200)    NULL,
    client_ip       NVARCHAR(45)     NULL,
    user_agent      NVARCHAR(400)    NULL,
    session_ref     NVARCHAR(24)     NULL,              -- one-way hash of the session id, never the id itself
    correlation_id  NVARCHAR(64)     NULL,
    module          NVARCHAR(40)     NOT NULL,
    submodule       NVARCHAR(60)     NULL,
    action          NVARCHAR(60)     NOT NULL,
    object_type     NVARCHAR(60)     NULL,
    object_id       NVARCHAR(64)     NULL,
    transaction_ref NVARCHAR(100)    NULL,
    outcome         NVARCHAR(10)     NOT NULL CONSTRAINT ck_audit_outcome CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILED')),
    severity        NVARCHAR(10)     NOT NULL CONSTRAINT ck_audit_severity CHECK (severity IN ('INFO', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    reason          NVARCHAR(1000)   NULL,
    alert           BIT              NOT NULL CONSTRAINT df_audit_alert DEFAULT 0,
    before_json     NVARCHAR(MAX)    NULL,
    after_json      NVARCHAR(MAX)    NULL,
    prev_hash       BINARY(32)       NOT NULL,
    hash            BINARY(32)       NOT NULL
);
CREATE INDEX ix_audit_event_time ON aud.audit_event (occurred_at);
CREATE INDEX ix_audit_event_object ON aud.audit_event (object_type, object_id);
CREATE INDEX ix_audit_event_actor ON aud.audit_event (actor_user_id, occurred_at);
GO

CREATE TABLE aud.audit_chain_head (
    id        TINYINT    NOT NULL CONSTRAINT pk_audit_chain_head PRIMARY KEY CONSTRAINT ck_audit_chain_single CHECK (id = 1),
    last_seq  BIGINT     NOT NULL,
    last_hash BINARY(32) NOT NULL
);
INSERT INTO aud.audit_chain_head (id, last_seq, last_hash) VALUES (1, 0, 0x0000000000000000000000000000000000000000000000000000000000000000);
GO

-- Append-only: no UPDATE or DELETE through any path, including the application login.
-- (Deployment additionally grants the application role INSERT/SELECT only on this table.)
CREATE TRIGGER aud.trg_audit_event_append_only ON aud.audit_event
INSTEAD OF UPDATE, DELETE
AS
BEGIN
    THROW 51000, 'aud.audit_event is append-only', 1;
END;
GO
