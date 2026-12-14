-- Increment 162 (2026-12-13): branch-scoped access, core (TOR 1.6, 11.9, 27.2.10 least privilege, 29.6;
-- F-security-model section 1 rule 3). Each permission says how it is scoped:
--   SYSTEM: an entity-wide action (configuration, chart of accounts, users and grants, consolidation, national feeds);
--           only a grant without an office or fund limit (head office) holds it.
--   SHARED: reference data every office reads (chart of accounts, offices, suppliers, settings); any grant holds it.
--   OFFICE: the records of an office (receipts, vouchers, journals, bills, assets ...); a grant holds it for its offices
--           (and the units below them when it includes descendants) and its fund. Lists are filtered to those offices.
-- New permissions default to OFFICE, which stays head-office-only until the module filters its lists by office.

ALTER TABLE iam.permission ADD scope_kind NVARCHAR(10) NOT NULL CONSTRAINT df_permission_scope_kind DEFAULT 'OFFICE' CONSTRAINT ck_permission_scope_kind CHECK (scope_kind IN ('SYSTEM', 'SHARED', 'OFFICE')); -- How the permission is scoped: SYSTEM (entity-wide, head office only), SHARED (reference data every office reads) or OFFICE (records of the grant's offices and fund)
GO

UPDATE iam.permission SET scope_kind = 'SHARED' WHERE code IN (
    'acct:coa:read', 'acct:fx:read', 'acct:period:read',
    'cfg:config:read', 'cfg:numbering:read',
    'doc:template:read',
    'iam:role:read',
    'org:unit:read',
    'sup:supplier:read', 'sup:claimant:read',
    'wf:definition:read');

UPDATE iam.permission SET scope_kind = 'SYSTEM' WHERE code IN (
    -- General ledger set-up, entity-wide close, cost allocation across offices, head office / branch entries
    'acct:alloc:approve', 'acct:alloc:manage', 'acct:alloc:read',
    'acct:coa:approve', 'acct:coa:delete', 'acct:coa:manage',
    'acct:fx:approve', 'acct:fx:maintain', 'acct:fx:revalue',
    'acct:interbranch:post',
    'acct:period:manage', 'acct:period:reopen',
    'acct:rule:approve', 'acct:rule:manage', 'acct:segment:manage',
    -- Tax returns of the entity (one TIN) and supplier balance confirmations
    'ap:tax:approve', 'ap:tax:confidential', 'ap:tax:prepare', 'ap:confirm:manage',
    -- Audit log
    'aud:audit:read', 'aud:audit:verify',
    -- Billing set-up
    'bill:eis:admin', 'bill:gateway:approve', 'bill:charge:approve', 'bill:template:approve', 'bill:template:manage',
    -- Check set-up and bank interfaces
    'chk:interface:approve', 'chk:interface:manage', 'chk:positive-pay:decide', 'chk:positive-pay:manage',
    'chk:rule:approve', 'chk:rule:manage',
    -- COA audit findings
    'coa:findings:manage', 'coa:findings:read',
    -- Document templates
    'doc:template:approve', 'doc:template:manage',
    -- Statement layouts and cash forecasts of the entity
    'rpt:statement:approve', 'rpt:statement:manage', 'rpt:forecast:approve', 'rpt:forecast:prepare',
    -- Asset classes
    'fa:class:approve',
    -- Users, roles and grants
    'iam:apikey:manage', 'iam:grant:approve', 'iam:grant:read', 'iam:grant:request', 'iam:grant:revoke',
    'iam:security:alert', 'iam:user:manage', 'iam:user:read',
    -- Imports and integrations
    'imp:job:read', 'imp:job:upload',
    'intg:feed:manage', 'intg:feed:read', 'intg:feed:run', 'intg:outbox:admin', 'intg:outbox:read',
    -- Item master and costing
    'inv:item:manage', 'inv:costing:approve',
    -- Notification delivery and operations
    'ntf:delivery:manage', 'ntf:delivery:read',
    'ops:error:manage', 'ops:log:read', 'ops:retention:approve', 'ops:retention:hold', 'ops:retention:manage',
    'ops:retention:read', 'ops:retention:witness',
    -- Organization structure and funds
    'org:fund:approve', 'org:fund:request', 'org:unit:manage',
    -- Games, national sales and prize uploads, reallocations
    'rev:game:manage', 'rev:prize:upload', 'rev:sales:upload', 'rev:sales:approve', 'rev:realloc:approve', 'rev:realloc:request',
    -- Supplier master
    'sup:supplier:approve', 'sup:supplier:manage', 'sup:bank:unmask',
    -- Settings and numbering
    'cfg:config:approve', 'cfg:config:define', 'cfg:config:propose', 'cfg:config:raw', 'cfg:numbering:manage',
    -- Workflow set-up
    'wf:calendar:approve', 'wf:calendar:manage', 'wf:definition:approve', 'wf:definition:manage', 'wf:delegation:manage');
