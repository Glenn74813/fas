-- Import pipeline: upload history and every row kept for preview, error reports and reconciliation (MP §18,
-- TOR 1.19, 9.2, 27.5.7-27.5.9).

CREATE SCHEMA imp;
GO

CREATE TABLE imp.import_job (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_import_job PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_import_job_public UNIQUE,
    type_code       NVARCHAR(40)     NOT NULL,
    file_name       NVARCHAR(255)    NOT NULL,
    attachment_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT fk_imp_attachment REFERENCES doc.attachment (public_id),
    file_sha256     NCHAR(64)        NOT NULL,
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_imp_status CHECK (status IN
                        ('FILE_REJECTED', 'HAS_ERRORS', 'VALIDATED', 'PENDING_APPROVAL', 'COMMITTED', 'REJECTED', 'CANCELLED')),
    file_errors     NVARCHAR(4000)   NULL,
    total_rows      INT              NOT NULL,
    valid_rows      INT              NOT NULL,
    invalid_rows    INT              NOT NULL,
    duplicate_rows  INT              NOT NULL,
    declared_rows   INT              NULL,
    declared_total  DECIMAL(19,4)    NULL,
    computed_total  DECIMAL(19,4)    NULL,
    uploaded_by     BIGINT           NOT NULL CONSTRAINT fk_imp_uploader REFERENCES iam.fas_user (id),
    uploaded_at     DATETIME2(3)     NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_imp_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    committed_rows  INT              NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_imp_counts CHECK (valid_rows + invalid_rows + duplicate_rows = total_rows),
    CONSTRAINT ck_imp_committed_reconciles CHECK (status <> 'COMMITTED' OR committed_rows = valid_rows),
    CONSTRAINT ck_imp_sod CHECK (decided_by IS NULL OR decided_by <> uploaded_by)
);
CREATE INDEX ix_imp_uploader ON imp.import_job (uploaded_by, uploaded_at);
-- The same file cannot be pending or committed twice for the same type.
CREATE UNIQUE INDEX uq_imp_file_once ON imp.import_job (type_code, file_sha256) WHERE status IN ('PENDING_APPROVAL', 'COMMITTED');

CREATE TABLE imp.import_row (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_import_row PRIMARY KEY,
    job_id        BIGINT          NOT NULL CONSTRAINT fk_impr_job REFERENCES imp.import_job (id),
    row_no        INT             NOT NULL,
    status        NVARCHAR(10)    NOT NULL CONSTRAINT ck_impr_status CHECK (status IN ('VALID', 'INVALID', 'DUPLICATE')),
    values_json   NVARCHAR(MAX)   NOT NULL,
    errors        NVARCHAR(2000)  NULL,
    duplicate_key NVARCHAR(200)   NULL,
    CONSTRAINT uq_impr_row UNIQUE (job_id, row_no)
);
CREATE INDEX ix_impr_status ON imp.import_row (job_id, status, row_no);
