-- Increment 64: reporting dimensions of financial units (TOR 1.2, 2.1.2, 10.1.2). Every office is classified by the
-- sector, department, division, area, region and branch it falls under, so module reports can be run for one of them.
-- By default a unit takes each dimension from the nearest unit of that type above it (or itself) in the structure; an
-- assignment sets one across the structure, e.g. a branch under the Branch Operations Sector placed in a region.

CREATE TABLE org.unit_dimension (
    org_unit_id    BIGINT         NOT NULL CONSTRAINT fk_udim_unit REFERENCES org.org_unit (id),
    dimension      NVARCHAR(30)   NOT NULL CONSTRAINT fk_udim_type REFERENCES org.unit_type (code),
    value_unit_id  BIGINT         NOT NULL CONSTRAINT fk_udim_value REFERENCES org.org_unit (id),
    reason         NVARCHAR(500)  NOT NULL,
    set_by         BIGINT         NOT NULL CONSTRAINT fk_udim_by REFERENCES iam.fas_user (id),
    set_at         DATETIME2(3)   NOT NULL,
    CONSTRAINT pk_unit_dimension PRIMARY KEY (org_unit_id, dimension),
    CONSTRAINT ck_udim_not_self CHECK (value_unit_id <> org_unit_id)
);
GO

-- Each unit as it now stands: its latest version's name, type and parent.
CREATE VIEW org.v_unit_current AS
SELECT u.id, u.public_id, u.code, v.name, v.unit_type, v.parent_unit_id
FROM org.org_unit u
CROSS APPLY (SELECT TOP 1 x.name, x.unit_type, x.parent_unit_id FROM org.org_unit_version x WHERE x.org_unit_id = u.id ORDER BY x.valid_from DESC) v;
GO

-- One row per unit and dimension: the unit the dimension resolves to. Walking up from the unit, the nearest level that
-- has an assignment for the dimension or is itself of that type wins; at the same level an assignment wins.
CREATE VIEW org.v_unit_dimension AS
WITH up AS (
    SELECT c.id AS unit_id, c.id AS at_id, 0 AS depth FROM org.v_unit_current c
    UNION ALL
    SELECT up.unit_id, p.parent_unit_id, up.depth + 1
    FROM up JOIN org.v_unit_current p ON p.id = up.at_id
    WHERE p.parent_unit_id IS NOT NULL AND up.depth < 30
), hits AS (
    SELECT up.unit_id, c.unit_type AS dimension, c.id AS value_unit_id, up.depth, 1 AS pri
    FROM up JOIN org.v_unit_current c ON c.id = up.at_id
    UNION ALL
    SELECT up.unit_id, a.dimension, a.value_unit_id, up.depth, 0
    FROM up JOIN org.unit_dimension a ON a.org_unit_id = up.at_id
), ranked AS (
    SELECT unit_id, dimension, value_unit_id, ROW_NUMBER() OVER (PARTITION BY unit_id, dimension ORDER BY depth, pri) AS rn FROM hits
)
SELECT unit_id, dimension, value_unit_id FROM ranked WHERE rn = 1;
GO

-- The unit view the ad hoc reports join, now with the name of each reporting dimension.
CREATE OR ALTER VIEW org.v_unit AS
SELECT u.id, u.code, v.name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'SECTOR') AS sector_name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'DEPARTMENT') AS department_name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'DIVISION') AS division_name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'AREA') AS area_name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'REGION') AS region_name,
       (SELECT c.name FROM org.v_unit_dimension d JOIN org.v_unit_current c ON c.id = d.value_unit_id WHERE d.unit_id = u.id AND d.dimension = 'BRANCH') AS branch_name
FROM org.org_unit u
OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = u.id ORDER BY x.valid_from DESC) v;
GO
