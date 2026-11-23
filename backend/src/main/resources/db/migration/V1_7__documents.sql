-- Attachments (TOR 12.3, 22.4.5, 24.1.6, 24.4). Bytes live in the content-addressed file store; the database keeps
-- the reference, detected type, size, SHA-256 and scan record.

CREATE SCHEMA doc;
GO

CREATE TABLE doc.attachment (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_attachment PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_attachment_public UNIQUE,
    owner_type   NVARCHAR(40)     NOT NULL,
    owner_ref    NVARCHAR(100)    NOT NULL,
    file_name    NVARCHAR(255)    NOT NULL,
    content_type NVARCHAR(120)    NOT NULL,
    size_bytes   BIGINT           NOT NULL CONSTRAINT ck_att_size CHECK (size_bytes > 0),
    sha256       NCHAR(64)        NOT NULL,
    scan_engine  NVARCHAR(100)    NOT NULL,
    uploaded_by  BIGINT           NULL CONSTRAINT fk_att_uploader REFERENCES iam.fas_user (id),
    uploaded_at  DATETIME2(3)     NOT NULL,
    row_version  BIGINT           NOT NULL
);
CREATE INDEX ix_att_owner ON doc.attachment (owner_type, owner_ref);
CREATE INDEX ix_att_sha ON doc.attachment (sha256);
GO

-- Attachment records are never deleted (records retention, MP §19).
CREATE TRIGGER doc.trg_attachment_no_delete ON doc.attachment
INSTEAD OF DELETE
AS
BEGIN
    THROW 51003, 'doc.attachment rows cannot be deleted', 1;
END;
GO
