-- Versioned configuration under maker-checker (G §7) and official document numbering (G §7, TOR 26.3.3).

CREATE TABLE cfg.config_key (
    config_key  NVARCHAR(150) NOT NULL CONSTRAINT pk_config_key PRIMARY KEY,
    description NVARCHAR(500) NOT NULL,
    value_type  NVARCHAR(10)  NOT NULL CONSTRAINT ck_ck_type CHECK (value_type IN ('STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'JSON')),
    scope_type  NVARCHAR(10)  NOT NULL CONSTRAINT ck_ck_scope CHECK (scope_type IN ('GLOBAL', 'ORG_UNIT', 'FUND')),
    created_at  DATETIME2(3)  NOT NULL,
    created_by  BIGINT        NULL
);

CREATE TABLE cfg.config_version (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_config_version PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_config_version_public UNIQUE,
    config_key      NVARCHAR(150)    NOT NULL CONSTRAINT fk_cv_key REFERENCES cfg.config_key (config_key),
    scope_ref       NVARCHAR(60)     NOT NULL,     -- '' = global
    value_text      NVARCHAR(MAX)    NOT NULL,
    effective_from  DATE             NOT NULL,
    effective_to    DATE             NULL,
    status          NVARCHAR(20)     NOT NULL
        CONSTRAINT ck_cv_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    proposed_by     BIGINT           NOT NULL,
    proposed_at     DATETIME2(3)     NOT NULL,
    proposal_reason NVARCHAR(1000)   NOT NULL,
    decided_by      BIGINT           NULL,
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_cv_period CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_cv_sod06 CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
-- At most one approved version can start on a given day for a key and scope.
CREATE UNIQUE INDEX uq_cv_approved_start ON cfg.config_version (config_key, scope_ref, effective_from)
    WHERE status = 'APPROVED';
CREATE INDEX ix_cv_lookup ON cfg.config_version (config_key, scope_ref, status, effective_from);

CREATE TABLE cfg.number_series (
    id               BIGINT IDENTITY  NOT NULL CONSTRAINT pk_number_series PRIMARY KEY,
    public_id        UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_number_series_public UNIQUE,
    code             NVARCHAR(30)     NOT NULL CONSTRAINT uq_number_series_code UNIQUE,
    name             NVARCHAR(200)    NOT NULL,
    document_type    NVARCHAR(60)     NOT NULL,
    scope_dimensions NVARCHAR(100)    NOT NULL,
    reset_policy     NVARCHAR(10)     NOT NULL CONSTRAINT ck_ns_reset CHECK (reset_policy IN ('NEVER', 'YEARLY')),
    active           BIT              NOT NULL,
    created_at       DATETIME2(3)     NOT NULL,
    created_by       BIGINT           NULL,
    row_version      BIGINT           NOT NULL
);

CREATE TABLE cfg.number_counter (
    series_id  BIGINT        NOT NULL CONSTRAINT fk_nc_series REFERENCES cfg.number_series (id),
    scope_key  NVARCHAR(200) NOT NULL,
    next_value BIGINT        NOT NULL CONSTRAINT ck_nc_positive CHECK (next_value >= 1),
    CONSTRAINT pk_number_counter PRIMARY KEY (series_id, scope_key)
);

CREATE TABLE cfg.number_allocation (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_number_allocation PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_number_allocation_public UNIQUE,
    series_id         BIGINT           NOT NULL CONSTRAINT fk_na_series REFERENCES cfg.number_series (id),
    scope_key         NVARCHAR(200)    NOT NULL,
    seq               BIGINT           NOT NULL,
    formatted         NVARCHAR(60)     NOT NULL,
    status            NVARCHAR(10)     NOT NULL CONSTRAINT ck_na_status CHECK (status IN ('ISSUED', 'VOID')),
    business_date     DATE             NOT NULL,
    document_type     NVARCHAR(60)     NULL,
    document_ref      NVARCHAR(100)    NULL,
    format_version_id UNIQUEIDENTIFIER NOT NULL,
    allocated_at      DATETIME2(3)     NOT NULL,
    allocated_by      BIGINT           NULL,
    voided_at         DATETIME2(3)     NULL,
    voided_by         BIGINT           NULL,
    void_reason       NVARCHAR(1000)   NULL,
    CONSTRAINT uq_na_sequence UNIQUE (series_id, scope_key, seq),
    CONSTRAINT uq_na_number UNIQUE (series_id, formatted),
    CONSTRAINT ck_na_void_reason CHECK (status = 'ISSUED' OR void_reason IS NOT NULL)
);
GO

-- Issued numbers are permanent: never deleted, never renumbered; the only change allowed is ISSUED -> VOID.
CREATE TRIGGER cfg.trg_number_allocation_no_delete ON cfg.number_allocation
INSTEAD OF DELETE
AS
BEGIN
    THROW 51001, 'cfg.number_allocation rows cannot be deleted; void the number instead', 1;
END;
GO

CREATE TRIGGER cfg.trg_number_allocation_guard ON cfg.number_allocation
AFTER UPDATE
AS
BEGIN
    IF EXISTS (
        SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
        WHERE i.seq <> d.seq OR i.formatted <> d.formatted OR i.scope_key <> d.scope_key OR i.series_id <> d.series_id
           OR i.business_date <> d.business_date OR d.status = 'VOID')
        THROW 51002, 'Only ISSUED -> VOID is allowed on cfg.number_allocation', 1;
END;
GO
