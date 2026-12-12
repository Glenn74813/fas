-- Increment 84, data integration (TOR 9.1-9.3).
-- 9.3: the details the uploader states with a file (their reference, the period it covers, the fund and the office it
-- is for, remarks) are kept on the upload. The fund and office fill blank cells of the fund and office columns and
-- every other cell must agree with them; every row's date must fall in the period. Each upload also records the
-- version of its type's required format (template) it was checked against.
ALTER TABLE imp.import_job ADD
    upload_reference NVARCHAR(60)   NULL, -- the uploader's own reference, e.g. a transmittal or batch number
    upload_period    NCHAR(7)       NULL, -- yyyy-MM
    fund_code        NVARCHAR(30)   NULL,
    office_code      NVARCHAR(30)   NULL,
    remarks          NVARCHAR(1000) NULL,
    format_version   INT            NULL;
GO

-- 9.2: the upload history is searched by type, uploader, date and status.
CREATE INDEX ix_imp_job_type_time ON imp.import_job (type_code, uploaded_at);
CREATE INDEX ix_imp_job_status_time ON imp.import_job (status, uploaded_at);
GO

-- 9.3: the required format of each upload type, one row per version. A new version is recorded when the columns of a
-- type change (name, required, data type, length or description); the history is kept.
CREATE TABLE imp.import_format (
    id           BIGINT IDENTITY NOT NULL CONSTRAINT pk_import_format PRIMARY KEY,
    type_code    NVARCHAR(40)    NOT NULL,
    version_no   INT             NOT NULL,
    spec_sha256  NCHAR(64)       NOT NULL, -- SHA-256 of columns_json
    columns_json NVARCHAR(MAX)   NOT NULL,
    effective_at DATETIME2(3)    NOT NULL, -- UTC, when this version came into use
    CONSTRAINT uq_import_format UNIQUE (type_code, version_no),
    CONSTRAINT ck_import_format_version CHECK (version_no >= 1)
);
GO

CREATE TRIGGER imp.trg_import_format_kept ON imp.import_format AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52841, 'Upload format versions are kept on record and cannot be changed or deleted (TOR 9.3)', 1;
END;
GO
