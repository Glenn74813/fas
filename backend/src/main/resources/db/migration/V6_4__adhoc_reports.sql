-- Ad hoc reports (MP-5.6-21; TOR 6.2, 6.11, 13.8(5), 25.1.15(3)) and the read views other modules may join for them.

-- Published read views (D §1): a module that shows office or supplier names on its records joins these, never the
-- tables behind them. Each gives the current name.
CREATE VIEW org.v_unit AS
SELECT u.id, u.code, v.name
FROM org.org_unit u
OUTER APPLY (SELECT TOP 1 x.name FROM org.org_unit_version x WHERE x.org_unit_id = u.id ORDER BY x.valid_from DESC) v;
GO

CREATE VIEW sup.v_supplier AS
SELECT s.id, s.code, s.name, s.tin FROM sup.supplier s;
GO

-- A saved report definition: the records it reports on and the fields, filters, grouping and sort chosen (JSON). Only
-- its owner changes it; shared, others with the records' permission may run it. Each save keeps the version before.
CREATE TABLE rpt.adhoc_report (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_adhoc_report PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_adhoc_report_public UNIQUE,
    name            NVARCHAR(200)    NOT NULL,
    dataset_code    NVARCHAR(40)     NOT NULL,
    definition_json NVARCHAR(MAX)    NOT NULL,
    owner_id        BIGINT           NOT NULL CONSTRAINT fk_adhoc_owner REFERENCES iam.fas_user (id),
    shared          BIT              NOT NULL,
    version_no      INT              NOT NULL,
    archived        BIT              NOT NULL,
    created_at      DATETIME2(3)     NOT NULL,
    updated_at      DATETIME2(3)     NOT NULL,
    row_version     BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_adhoc_report_name ON rpt.adhoc_report (owner_id, name) WHERE archived = 0;

CREATE TABLE rpt.adhoc_report_version (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_adhoc_report_version PRIMARY KEY,
    report_id       BIGINT           NOT NULL CONSTRAINT fk_arv_report REFERENCES rpt.adhoc_report (id),
    version_no      INT              NOT NULL,
    name            NVARCHAR(200)    NOT NULL,
    definition_json NVARCHAR(MAX)    NOT NULL,
    saved_by        BIGINT           NOT NULL CONSTRAINT fk_arv_user REFERENCES iam.fas_user (id),
    saved_at        DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_arv_version UNIQUE (report_id, version_no)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('rpt:adhoc:run', 'financialreporting', N'Build, run and save ad hoc reports on the records one may read'),
    ('rpt:adhoc:share', 'financialreporting', N'Share saved ad hoc reports with other users');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('ACCOUNTANT', 'rpt:adhoc:run'), ('CHIEF_ACCOUNTANT', 'rpt:adhoc:run'), ('CONTROLLER', 'rpt:adhoc:run'), ('AUDITOR', 'rpt:adhoc:run'),
    ('AP_CLERK', 'rpt:adhoc:run'), ('AP_DEPARTMENT_MANAGER', 'rpt:adhoc:run'), ('AR_ACCOUNTANT', 'rpt:adhoc:run'),
    ('AR_SUPERVISOR', 'rpt:adhoc:run'), ('TREASURER', 'rpt:adhoc:run'),
    ('CHIEF_ACCOUNTANT', 'rpt:adhoc:share'), ('CONTROLLER', 'rpt:adhoc:share'), ('AP_DEPARTMENT_MANAGER', 'rpt:adhoc:share'),
    ('AR_SUPERVISOR', 'rpt:adhoc:share')
) AS m (role_code, p) ON r.code = m.role_code;
