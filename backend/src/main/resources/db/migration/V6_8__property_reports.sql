-- Property reports for management (TOR 22.3.4): the property register is a dataset of the ad hoc report builder, so the
-- property office may build, view, download, print and save reports on it.
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'rpt:adhoc:run' FROM iam.role r WHERE r.code IN ('PROPERTY_OFFICER', 'PROPERTY_APPROVER')
    AND NOT EXISTS (SELECT 1 FROM iam.role_permission p WHERE p.role_id = r.id AND p.permission_code = 'rpt:adhoc:run');
