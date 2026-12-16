-- Increment 181 (2026-12-16): TOR 25.1.1 and 25.1.2, sales, remittance and agent master uploads from the lottery
-- systems provider / Branch Operations Sector. PCSO has not sent the provider's file specification (CL-033, CL-069), so
-- a demo layout (header, detail and trailer records with the file sequence, record count and control total) is used
-- until the provider's approved specification replaces it.

-- Every provider file accepted, with its original bytes, so a file is never loaded twice and a gap in the provider's
-- file numbering is seen. Rejected files are not kept here (they are audited); the upload the file became is linked.
CREATE TABLE ar.provider_file (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_provider_file PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ar_provider_file_public UNIQUE,
    provider_code NVARCHAR(10)     NOT NULL,
    file_kind     NVARCHAR(20)     NOT NULL,          -- SALES, REMITTANCE or AGENT_MASTER
    file_seq      INT              NOT NULL,
    business_date DATE             NOT NULL,
    file_name     NVARCHAR(260)    NOT NULL,
    encoding      NVARCHAR(10)     NOT NULL,          -- FIXED (fixed-width text) or CSV (comma-delimited records)
    sha256        CHAR(64)         NOT NULL CONSTRAINT uq_ar_provider_file_sha UNIQUE,
    content       VARBINARY(MAX)   NOT NULL,
    record_count  INT              NOT NULL,
    control_total DECIMAL(19, 2)   NOT NULL,
    import_job    UNIQUEIDENTIFIER NOT NULL,          -- imp.import_job.public_id
    warnings      NVARCHAR(2000)   NULL,
    uploaded_by   BIGINT           NOT NULL,
    uploaded_at   DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_ar_provider_file_seq UNIQUE (provider_code, file_kind, file_seq)
);
CREATE INDEX ix_ar_provider_file_uploaded ON ar.provider_file (uploaded_at);
GO

-- The agent master file's history (TOR 25.1.2): every change to an agent, from an upload or the screen, with the date it
-- takes effect, the values before and after, and whether it is applied, still scheduled (a later effective date) or
-- superseded by a later change before its date came.
CREATE TABLE ar.agent_master_change (
    id             BIGINT IDENTITY NOT NULL CONSTRAINT pk_ar_agent_master_change PRIMARY KEY,
    agency_code    NVARCHAR(30)    NOT NULL,
    change_kind    NVARCHAR(12)    NOT NULL,          -- NEW, UPDATE, DEACTIVATE, REACTIVATE
    effective_date DATE            NOT NULL,
    values_json    NVARCHAR(MAX)   NOT NULL,
    before_json    NVARCHAR(MAX)   NULL,
    source         NVARCHAR(10)    NOT NULL,          -- UPLOAD or SCREEN
    import_job     NVARCHAR(40)    NULL,
    status         NVARCHAR(12)    NOT NULL,          -- APPLIED, SCHEDULED, SUPERSEDED, FAILED
    problem        NVARCHAR(1000)  NULL,
    recorded_by    BIGINT          NULL,
    recorded_at    DATETIME2(3)    NOT NULL,
    applied_at     DATETIME2(3)    NULL
);
CREATE INDEX ix_ar_agent_master_change_code ON ar.agent_master_change (agency_code, effective_date);
CREATE INDEX ix_ar_agent_master_change_due ON ar.agent_master_change (status, effective_date);
CREATE INDEX ix_ar_agent_master_change_job ON ar.agent_master_change (import_job);
GO

-- How far ahead of the sales date an advance sale's draw may be (demo 30 days until PCSO approves its own).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('rev.advance-sales-max-days', N'Advance sales: the latest draw an advance sale may be for, in days after the sales date (sales upload check, TOR 25.1.1; demo 30 until PCSO approves its own)',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO
