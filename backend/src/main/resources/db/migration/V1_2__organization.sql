-- Effective-dated organization structure (TOR 1.2-1.4) and funds (TOR 11.2).

CREATE TABLE org.unit_type (
    code       NVARCHAR(30)  NOT NULL CONSTRAINT pk_unit_type PRIMARY KEY,
    name       NVARCHAR(100) NOT NULL,
    sort_order INT           NOT NULL
);

-- Classification terms used in the TOR (1.2, 19.3, 29.6). Further types can be added as reference data.
INSERT INTO org.unit_type (code, name, sort_order) VALUES
    ('HEAD_OFFICE', N'Head Office', 10),
    ('SECTOR', N'Sector', 20),
    ('DEPARTMENT', N'Department', 30),
    ('DIVISION', N'Division', 40),
    ('UNIT', N'Unit', 50),
    ('AREA', N'Area', 60),
    ('REGION', N'Region', 70),
    ('BRANCH', N'Branch', 80),
    ('SATELLITE_OFFICE', N'Satellite Office', 90);

CREATE TABLE org.fund (
    code   NVARCHAR(30)  NOT NULL CONSTRAINT pk_fund PRIMARY KEY,
    name   NVARCHAR(100) NOT NULL,
    active BIT           NOT NULL CONSTRAINT df_fund_active DEFAULT 1
);

-- The three funds the TOR names explicitly (11.2, 10.2.9). Printing Cost Fund awaits CL-011 and is not assumed.
INSERT INTO org.fund (code, name) VALUES
    ('OPERATING', N'Operating Fund'),
    ('CHARITY', N'Charity Fund'),
    ('PRIZE', N'Prize Fund');

CREATE TABLE org.org_unit (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_org_unit PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_org_unit_public UNIQUE,
    code        NVARCHAR(30)     NOT NULL CONSTRAINT uq_org_unit_code UNIQUE,
    created_at  DATETIME2(3)     NOT NULL,
    created_by  BIGINT           NULL,
    row_version BIGINT           NOT NULL
);

CREATE TABLE org.org_unit_version (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_org_unit_version PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_org_unit_version_public UNIQUE,
    org_unit_id    BIGINT           NOT NULL CONSTRAINT fk_ouv_unit REFERENCES org.org_unit (id),
    name           NVARCHAR(200)    NOT NULL,
    unit_type      NVARCHAR(30)     NOT NULL CONSTRAINT fk_ouv_type REFERENCES org.unit_type (code),
    parent_unit_id BIGINT           NULL CONSTRAINT fk_ouv_parent REFERENCES org.org_unit (id),
    valid_from     DATE             NOT NULL,
    valid_to       DATE             NULL,
    change_reason  NVARCHAR(500)    NOT NULL,
    created_at     DATETIME2(3)     NOT NULL,
    created_by     BIGINT           NULL,
    row_version    BIGINT           NOT NULL,
    CONSTRAINT uq_ouv_unit_from UNIQUE (org_unit_id, valid_from),
    CONSTRAINT ck_ouv_period CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_ouv_not_own_parent CHECK (parent_unit_id IS NULL OR parent_unit_id <> org_unit_id)
);
CREATE INDEX ix_ouv_effective ON org.org_unit_version (valid_from, valid_to) INCLUDE (org_unit_id, parent_unit_id);
CREATE INDEX ix_ouv_parent ON org.org_unit_version (parent_unit_id);
