-- Increment 74, template approval and version control (TOR 1.22; MP-13.1-03; CL-102c). Every kind of template is
-- versioned the same way: a version is proposed by one person and approved by another, takes effect on its effective
-- date (a later date shows it as scheduled), and every version stays on record. An earlier version is brought back by
-- proposing a copy of it ("restore"), which goes through the same approval. A scheduled version can be retired before
-- it takes effect. Printing uses the version in force on the document's date.

-- Document templates: the date each approved version takes effect, the version a proposal restores, and retirement.
-- APPROVED and SUPERSEDED versions are both history; which one is in force is decided by the effective dates.
ALTER TABLE doc.template_version ADD effective_from DATE NULL, restored_from_version INT NULL, retired_by BIGINT NULL,
    retired_at DATETIME2(3) NULL, retire_reason NVARCHAR(500) NULL;
GO

UPDATE doc.template_version SET effective_from = CAST(COALESCE(decided_at, prepared_at) AS DATE) WHERE status IN ('APPROVED', 'SUPERSEDED');
DROP INDEX uq_tv_approved ON doc.template_version;
ALTER TABLE doc.template_version DROP CONSTRAINT ck_tv_status;
ALTER TABLE doc.template_version ADD CONSTRAINT ck_tv_status CHECK (status IN ('PENDING', 'APPROVED', 'SUPERSEDED', 'REJECTED', 'RETIRED'));
ALTER TABLE doc.template_version ADD CONSTRAINT ck_tv_dated CHECK (status NOT IN ('APPROVED', 'SUPERSEDED', 'RETIRED') OR effective_from IS NOT NULL);
ALTER TABLE doc.template_version ADD CONSTRAINT ck_tv_retired CHECK (status <> 'RETIRED' OR (retired_by IS NOT NULL AND retired_at IS NOT NULL));
CREATE INDEX ix_tv_in_force ON doc.template_version (document_type, status, effective_from);

-- The date of the document printed, which chose the template version in force.
ALTER TABLE doc.print_log ADD document_date DATE NULL;
GO

CREATE TRIGGER doc.trg_template_version_kept ON doc.template_version AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52741, 'Template versions are kept on record and cannot be deleted (TOR 1.22)', 1;
END;
GO

-- Billing, e-invoice and e-receipt templates: version numbers per kind, effective dates, what changed, the version a
-- proposal restores, and retirement. RETIRED used to mean "replaced"; those versions are now SUPERSEDED, and RETIRED
-- is a scheduled version withdrawn before it took effect.
ALTER TABLE bill.template ADD version_no INT NULL, effective_from DATE NULL, change_note NVARCHAR(1000) NULL, restored_from_version INT NULL,
    retired_by BIGINT NULL, retired_at DATETIME2(3) NULL, retire_reason NVARCHAR(500) NULL;
GO

UPDATE t SET version_no = x.n
FROM bill.template t JOIN (SELECT id, ROW_NUMBER() OVER (PARTITION BY kind ORDER BY created_at, id) AS n FROM bill.template) x ON x.id = t.id;
ALTER TABLE bill.template DROP CONSTRAINT ck_btpl_status;
ALTER TABLE bill.template ADD CONSTRAINT ck_btpl_status CHECK (status IN ('PENDING', 'APPROVED', 'SUPERSEDED', 'REJECTED', 'RETIRED'));
UPDATE bill.template SET effective_from = CAST(COALESCE(decided_at, created_at) AS DATE) WHERE status IN ('APPROVED', 'RETIRED');
UPDATE bill.template SET status = 'SUPERSEDED' WHERE status = 'RETIRED';
ALTER TABLE bill.template ALTER COLUMN version_no INT NOT NULL;
CREATE UNIQUE INDEX uq_btpl_version ON bill.template (kind, version_no);
ALTER TABLE bill.template ADD CONSTRAINT ck_btpl_dated CHECK (status NOT IN ('APPROVED', 'SUPERSEDED', 'RETIRED') OR effective_from IS NOT NULL);
ALTER TABLE bill.template ADD CONSTRAINT ck_btpl_retired CHECK (status <> 'RETIRED' OR (retired_by IS NOT NULL AND retired_at IS NOT NULL));
GO

CREATE TRIGGER bill.trg_template_kept ON bill.template AFTER DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (SELECT 1 FROM deleted)
        THROW 52742, 'Billing, e-invoice and e-receipt template versions are kept on record and cannot be deleted (TOR 1.22)', 1;
END;
GO
