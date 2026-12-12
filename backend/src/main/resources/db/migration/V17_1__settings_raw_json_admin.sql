-- Increment 161 (2026-12-12): settings form editors grouped by module. Structured settings are edited in forms drawn
-- from each module's schema (served by the application, no table); viewing and editing a setting's value as raw JSON on
-- Settings is kept for configuration administrators. No new tables or columns.

INSERT INTO iam.permission (code, module, description) VALUES
    ('cfg:config:raw', 'systemconfiguration', N'View and edit settings as raw JSON on Settings (configuration administrators); changes still go through approval');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'CONFIG_ADMIN', N'Configuration Administrator',
     N'Proposes settings like a Configuration Maker and may also view and edit their values as raw JSON. Cannot approve settings.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CONFIG_ADMIN', 'cfg:config:read'), ('CONFIG_ADMIN', 'cfg:config:define'), ('CONFIG_ADMIN', 'cfg:config:propose'),
    ('CONFIG_ADMIN', 'cfg:config:raw'), ('CONFIG_ADMIN', 'cfg:numbering:read'), ('CONFIG_ADMIN', 'org:unit:read')) m (code, p)
    ON m.code = r.code;

-- SOD-06: whoever proposes settings cannot approve them.
INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Configuration Administrator and Configuration Approver cannot be held by the same person'
FROM iam.role a, iam.role b WHERE a.code = 'CONFIG_ADMIN' AND b.code = 'CONFIG_APPROVER';
