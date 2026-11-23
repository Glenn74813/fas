-- Retry-safe state-changing API calls (MP 17-04): a client may send an Idempotency-Key header; the first successful
-- response is kept for that user and key, and a retry with the same request gets the same response back instead of
-- doing the work twice. A different request under a used key is refused. Kept for a day.
CREATE TABLE ops.idempotency_key (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_idempotency_key PRIMARY KEY,
    user_id        BIGINT          NOT NULL,
    idem_key       NVARCHAR(100)   NOT NULL,
    request_hash   BINARY(32)      NOT NULL,
    method         NVARCHAR(10)    NOT NULL,
    path           NVARCHAR(400)   NOT NULL,
    status         NVARCHAR(12)    NOT NULL CONSTRAINT ck_idem_status CHECK (status IN ('IN_PROGRESS', 'DONE')),
    response_code  INT             NULL,
    content_type   NVARCHAR(100)   NULL,
    response_body  VARBINARY(MAX)  NULL,
    created_at     DATETIME2(3)    NOT NULL,
    completed_at   DATETIME2(3)    NULL,
    CONSTRAINT uq_idempotency_key UNIQUE (user_id, idem_key)
);
CREATE INDEX ix_idempotency_created ON ops.idempotency_key (created_at);
