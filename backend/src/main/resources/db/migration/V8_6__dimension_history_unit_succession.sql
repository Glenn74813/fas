-- Increment 65: the structure as it stood on a date, for reports before and after a re-categorisation (TOR 1.2, 1.3,
-- 1.4, 1.6). The version of a unit "now" is the one in force today, not a future one, and a closed unit is not offered
-- as a dimension value. Placements of offices across the structure are effective-dated: a new placement closes the one
-- before it from its effective date, and nothing is deleted or overwritten. A unit closing names its successor, which
-- takes over its balances through a balance-transfer journal approved like any other.

-- 1. Placements with effective dates. Existing placements took effect when they were set.
ALTER TABLE org.unit_dimension DROP CONSTRAINT pk_unit_dimension;
ALTER TABLE org.unit_dimension ADD id BIGINT IDENTITY NOT NULL;
ALTER TABLE org.unit_dimension ADD valid_from DATE NULL;
ALTER TABLE org.unit_dimension ADD valid_to DATE NULL;
-- a placement superseded on or before the day it was to start never took effect: kept, but not applied
ALTER TABLE org.unit_dimension ADD withdrawn BIT NOT NULL CONSTRAINT df_udim_withdrawn DEFAULT 0;
ALTER TABLE org.unit_dimension ADD ended_by BIGINT NULL CONSTRAINT fk_udim_ended_by REFERENCES iam.fas_user (id);
ALTER TABLE org.unit_dimension ADD ended_at DATETIME2(3) NULL;
ALTER TABLE org.unit_dimension ADD end_reason NVARCHAR(500) NULL;
GO

UPDATE org.unit_dimension SET valid_from = CAST(set_at AS DATE);
ALTER TABLE org.unit_dimension ALTER COLUMN valid_from DATE NOT NULL;
GO

ALTER TABLE org.unit_dimension ADD CONSTRAINT pk_unit_dimension PRIMARY KEY (id);
ALTER TABLE org.unit_dimension ADD CONSTRAINT ck_udim_dates CHECK (valid_to IS NULL OR valid_to >= valid_from);
ALTER TABLE org.unit_dimension ADD CONSTRAINT ck_udim_ended CHECK ((valid_to IS NULL AND withdrawn = 0) OR ended_by IS NOT NULL);
CREATE UNIQUE INDEX uq_udim_open ON org.unit_dimension (org_unit_id, dimension) WHERE valid_to IS NULL AND withdrawn = 0;
CREATE INDEX ix_udim_value ON org.unit_dimension (value_unit_id, dimension) INCLUDE (org_unit_id, valid_from, valid_to, withdrawn);
GO

-- History is kept: a placement is never deleted, and once made only its end (valid_to, withdrawn, who and why) is set.
CREATE TRIGGER org.trg_unit_dimension_history ON org.unit_dimension
AFTER UPDATE, DELETE
AS
BEGIN
    SET NOCOUNT ON;
    IF NOT EXISTS (SELECT 1 FROM inserted) AND EXISTS (SELECT 1 FROM deleted)
        THROW 51065, 'Placements of offices are history: end one with a new placement, never delete it', 1;
    IF EXISTS (SELECT 1 FROM inserted i JOIN deleted d ON d.id = i.id
               WHERE i.org_unit_id <> d.org_unit_id OR i.dimension <> d.dimension OR i.value_unit_id <> d.value_unit_id
                  OR i.valid_from <> d.valid_from OR i.reason <> d.reason OR i.set_by <> d.set_by OR i.set_at <> d.set_at
                  OR (d.valid_to IS NOT NULL AND (i.valid_to IS NULL OR i.valid_to <> d.valid_to)) OR (d.withdrawn = 1 AND i.withdrawn = 0))
        THROW 51066, 'A placement is not rewritten: only its end can be recorded', 1;
END;
GO

-- 2. Each unit as the structure stood on a date: the version in force then (in_force = 1), or for a unit closed by then
-- the last version it had (in_force = 0), so its records stay reported where it stood when it closed. Units not yet
-- created on the date are left out.
CREATE FUNCTION org.fn_unit_on(@asOf DATE)
RETURNS TABLE
AS RETURN
SELECT u.id, u.public_id, u.code, v.name, v.unit_type, v.parent_unit_id, v.valid_from, v.valid_to,
       CAST(CASE WHEN v.valid_to IS NULL OR v.valid_to >= @asOf THEN 1 ELSE 0 END AS BIT) AS in_force
FROM org.org_unit u
CROSS APPLY (SELECT TOP 1 x.name, x.unit_type, x.parent_unit_id, x.valid_from, x.valid_to FROM org.org_unit_version x
             WHERE x.org_unit_id = u.id AND x.valid_from <= @asOf ORDER BY x.valid_from DESC) v;
GO

-- Business date in Manila (the FAS keeps business dates in Asia/Manila).
CREATE FUNCTION org.fn_today()
RETURNS DATE
AS
BEGIN
    RETURN CAST(SWITCHOFFSET(SYSDATETIMEOFFSET(), '+08:00') AS DATE);
END;
GO

-- Each unit as it now stands: the version in force today. A future-dated reorganisation is not yet applied, and closed
-- units are left out.
CREATE OR ALTER VIEW org.v_unit_current AS
SELECT s.id, s.public_id, s.code, s.name, s.unit_type, s.parent_unit_id
FROM org.fn_unit_on(org.fn_today()) s
WHERE s.in_force = 1;
GO

-- 3. One row per unit and dimension as the structure and the placements stood on @asOf: walking up from the unit, the
-- nearest level that has a placement in force for the dimension or is itself of that type wins; at the same level a
-- placement wins.
CREATE FUNCTION org.fn_unit_dimension(@asOf DATE)
RETURNS TABLE
AS RETURN
WITH s AS (
    SELECT id, unit_type, parent_unit_id FROM org.fn_unit_on(@asOf)
), p AS (
    SELECT org_unit_id, dimension, value_unit_id FROM org.unit_dimension
    WHERE withdrawn = 0 AND valid_from <= @asOf AND (valid_to IS NULL OR valid_to >= @asOf)
), up AS (
    SELECT s.id AS unit_id, s.id AS at_id, 0 AS depth FROM s
    UNION ALL
    SELECT up.unit_id, x.parent_unit_id, up.depth + 1
    FROM up JOIN s x ON x.id = up.at_id
    WHERE x.parent_unit_id IS NOT NULL AND up.depth < 30
), hits AS (
    SELECT up.unit_id, x.unit_type AS dimension, x.id AS value_unit_id, up.depth, 1 AS pri
    FROM up JOIN s x ON x.id = up.at_id
    UNION ALL
    SELECT up.unit_id, p.dimension, p.value_unit_id, up.depth, 0
    FROM up JOIN p ON p.org_unit_id = up.at_id
), ranked AS (
    SELECT unit_id, dimension, value_unit_id, ROW_NUMBER() OVER (PARTITION BY unit_id, dimension ORDER BY depth, pri) AS rn FROM hits
)
SELECT unit_id, dimension, value_unit_id FROM ranked WHERE rn = 1;
GO

CREATE OR ALTER VIEW org.v_unit_dimension AS
SELECT unit_id, dimension, value_unit_id FROM org.fn_unit_dimension(org.fn_today());
GO

-- The unit view the ad hoc reports join: each unit's name now (or, if closed, its last name; if not yet in force, its
-- first) and the name of each reporting dimension it falls under today.
CREATE OR ALTER VIEW org.v_unit AS
SELECT u.id, u.code, COALESCE(n.name, f.name) AS name,
       d.sector_name, d.department_name, d.division_name, d.area_name, d.region_name, d.branch_name
FROM org.org_unit u
OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = u.id AND x.valid_from <= org.fn_today() ORDER BY x.valid_from DESC) n
OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = u.id ORDER BY x.valid_from) f
LEFT JOIN (
    SELECT ud.unit_id,
           MAX(CASE WHEN ud.dimension = 'SECTOR' THEN vn.name END) AS sector_name,
           MAX(CASE WHEN ud.dimension = 'DEPARTMENT' THEN vn.name END) AS department_name,
           MAX(CASE WHEN ud.dimension = 'DIVISION' THEN vn.name END) AS division_name,
           MAX(CASE WHEN ud.dimension = 'AREA' THEN vn.name END) AS area_name,
           MAX(CASE WHEN ud.dimension = 'REGION' THEN vn.name END) AS region_name,
           MAX(CASE WHEN ud.dimension = 'BRANCH' THEN vn.name END) AS branch_name
    FROM org.fn_unit_dimension(org.fn_today()) ud
    JOIN org.fn_unit_on(org.fn_today()) vn ON vn.id = ud.value_unit_id
    WHERE ud.dimension IN ('SECTOR', 'DEPARTMENT', 'DIVISION', 'AREA', 'REGION', 'BRANCH')
    GROUP BY ud.unit_id
) d ON d.unit_id = u.id;
GO

-- 4. Succession: the unit that takes over a closing unit's records and balances (TOR 1.3, 1.6). One standing successor
-- per unit; the balance-transfer journal prepared for it is recorded here (accounting's journal, by public ID).
CREATE TABLE org.unit_succession (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_unit_succession PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_usucc_public UNIQUE,
    from_unit_id         BIGINT           NOT NULL CONSTRAINT fk_usucc_from REFERENCES org.org_unit (id),
    to_unit_id           BIGINT           NOT NULL CONSTRAINT fk_usucc_to REFERENCES org.org_unit (id),
    effective_date       DATE             NOT NULL,          -- the successor answers for the unit from this date (the day after its last)
    reason               NVARCHAR(500)    NOT NULL,          -- e.g. the board resolution or office order
    named_by             BIGINT           NOT NULL CONSTRAINT fk_usucc_named_by REFERENCES iam.fas_user (id),
    named_at             DATETIME2(3)     NOT NULL,
    transfer_journal_id  UNIQUEIDENTIFIER NULL,              -- the balance-transfer journal (draft until approved)
    transfer_journal_no  NVARCHAR(60)     NULL,
    transfer_prepared_by BIGINT           NULL CONSTRAINT fk_usucc_prepared_by REFERENCES iam.fas_user (id),
    transfer_prepared_at DATETIME2(3)     NULL,
    withdrawn_by         BIGINT           NULL CONSTRAINT fk_usucc_withdrawn_by REFERENCES iam.fas_user (id),
    withdrawn_at         DATETIME2(3)     NULL,
    withdraw_reason      NVARCHAR(500)    NULL,
    CONSTRAINT ck_usucc_not_self CHECK (to_unit_id <> from_unit_id),
    CONSTRAINT ck_usucc_withdrawn CHECK ((withdrawn_at IS NULL AND withdrawn_by IS NULL) OR (withdrawn_at IS NOT NULL AND withdrawn_by IS NOT NULL AND withdraw_reason IS NOT NULL))
);
CREATE UNIQUE INDEX uq_usucc_standing ON org.unit_succession (from_unit_id) WHERE withdrawn_at IS NULL;
CREATE INDEX ix_usucc_to ON org.unit_succession (to_unit_id);
GO
