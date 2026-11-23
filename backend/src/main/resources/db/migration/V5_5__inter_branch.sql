-- Inter-branch accounting (TOR 1.6, 6.8, 6.9): entries between the head office and a branch post both sides at once to
-- the reciprocal accounts named in acct.reciprocal-accounts; the reciprocal reconciliation and the consolidated trial
-- balance (which offsets them) are reports.
INSERT INTO iam.permission (code, module, description) VALUES
    ('acct:interbranch:post', 'accounting', N'Post entries between the head office and a branch through the reciprocal accounts');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'acct:interbranch:post' FROM iam.role r WHERE r.code IN ('ACCOUNTANT', 'CHIEF_ACCOUNTANT');

-- PCSO's reciprocal accounts and which unit types are branches (not seeded, CL-091).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('acct.reciprocal-accounts', N'Inter-branch reciprocal accounts: JSON {"dueFromBranches" (head office''s account, kept by branch), "dueToHeadOffice" (each branch''s account), "branchTypes" (org unit types that are branches, e.g. ["BRANCH"])}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
