-- Permissions and baseline role templates for workflow, notifications, documents and imports (F §2-§4, PROP;
-- PCSO confirms under CL-008).

INSERT INTO iam.permission (code, module, description) VALUES
    ('wf:definition:read', 'workflow', N'View workflow definitions, versions and steps'),
    ('wf:definition:manage', 'workflow', N'Propose new workflow versions (routing, levels, amounts, SLAs)'),
    ('wf:definition:approve', 'workflow', N'Approve or reject proposed workflow versions'),
    ('wf:instance:read', 'workflow', N'View any approval and its history'),
    ('wf:task:reassign', 'workflow', N'Assign an open approval task to a specific eligible person'),
    ('wf:delegation:create', 'workflow', N'Delegate one''s own approval authority for a period'),
    ('wf:delegation:manage', 'workflow', N'Revoke anyone''s delegation'),
    ('imp:job:upload', 'imports', N'Upload files to the import pipeline (plus the import type''s own permission)'),
    ('imp:job:read', 'imports', N'View every upload and download uploaded files');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'WORKFLOW_ADMIN', N'Workflow Administrator', N'Proposes routing changes, reassigns tasks, manages delegations.', 1, 0),
    (NEWID(), 'WORKFLOW_APPROVER', N'Workflow Approver', N'Approves or rejects proposed routing changes.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.permission_code FROM iam.role r JOIN (VALUES
    ('WORKFLOW_ADMIN', 'wf:definition:read'), ('WORKFLOW_ADMIN', 'wf:definition:manage'), ('WORKFLOW_ADMIN', 'wf:task:reassign'),
    ('WORKFLOW_ADMIN', 'wf:delegation:manage'), ('WORKFLOW_ADMIN', 'wf:instance:read'), ('WORKFLOW_ADMIN', 'iam:user:read'),
    ('WORKFLOW_APPROVER', 'wf:definition:read'), ('WORKFLOW_APPROVER', 'wf:definition:approve'),
    ('AUDITOR', 'wf:definition:read'), ('AUDITOR', 'wf:instance:read'), ('AUDITOR', 'imp:job:read'),
    ('ORG_STRUCTURE_ADMIN', 'imp:job:upload'), ('ORG_STRUCTURE_ADMIN', 'wf:delegation:create'),
    ('SECURITY_ADMIN', 'wf:delegation:create'), ('CONFIG_APPROVER', 'wf:delegation:create')
) AS m (role_code, permission_code) ON r.code = m.role_code;

-- SOD-06 applies to routing changes too: whoever proposes a workflow version must not approve it.
INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-06',
       CASE WHEN a.id < b.id THEN a.id ELSE b.id END,
       CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Workflow Administrator and Workflow Approver cannot be held by the same person'
FROM iam.role a, iam.role b WHERE a.code = 'WORKFLOW_ADMIN' AND b.code = 'WORKFLOW_APPROVER';

-- Setting definition only (no value): which notification categories also go by SMS. Until PCSO approves a value,
-- SMS is not used (CL-041). Categories: TASK_PENDING, TASK_ESCALATED, WORKFLOW_OUTCOME.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('notifications.sms.categories',
     N'Comma-separated notification categories also sent by SMS (TASK_PENDING, TASK_ESCALATED, WORKFLOW_OUTCOME)',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);
