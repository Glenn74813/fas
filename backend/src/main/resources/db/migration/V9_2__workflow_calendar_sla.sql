-- Increment 72: approval workflow and SLA (TOR 1.17, 1.18, 2.1.17; CL-016 approval matrix, CL-041 SMS gateway).
-- 1. A business calendar: holidays proclaimed each year (regular and special non-working days, work suspensions) and the
--    office hours, each change proposed by one person and approved by another. SLA due times count working hours only.
-- 2. Escalation tiers per workflow step (after N working hours: notify or reassign, to a permission or a person,
--    optionally repeated) and a reminder before the due time (a share of the SLA); every firing is recorded once.
-- 3. A baseline approval matrix (amount bands, two to four levels with their roles, SLA hours, escalation roles) proposed
--    as new workflow versions from 1 January 2027, awaiting PCSO's approval (CL-016); the values are demo values.
-- 4. Approvals that bypassed the engine now go through it: PFRS valuations, disclosures, statement notes, petty cash
--    fund creation and check signing (signatories by amount band; a third signatory).

-- 1. Business calendar --------------------------------------------------------------------------------------------
CREATE TABLE wf.business_holiday (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_holiday PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_holiday_public UNIQUE,
    holiday_date         DATE             NOT NULL,
    name                 NVARCHAR(200)    NOT NULL,
    kind                 NVARCHAR(30)     NOT NULL
        CONSTRAINT ck_wf_holiday_kind CHECK (kind IN ('REGULAR', 'SPECIAL_NON_WORKING', 'WORK_SUSPENSION')),
    authority            NVARCHAR(300)    NOT NULL,   -- e.g. Proclamation No. 1006, s. 2025
    status               NVARCHAR(20)     NOT NULL
        CONSTRAINT ck_wf_holiday_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'REMOVAL_PENDING', 'REMOVED')),
    proposed_by          BIGINT           NOT NULL CONSTRAINT fk_wf_holiday_proposer REFERENCES iam.fas_user (id),
    proposed_at          DATETIME2(3)     NOT NULL,
    proposal_reason      NVARCHAR(1000)   NOT NULL,
    decided_by           BIGINT           NULL CONSTRAINT fk_wf_holiday_decider REFERENCES iam.fas_user (id),
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    removal_requested_by BIGINT           NULL CONSTRAINT fk_wf_holiday_remover REFERENCES iam.fas_user (id),
    removal_requested_at DATETIME2(3)     NULL,
    removal_reason       NVARCHAR(1000)   NULL,
    removal_decided_by   BIGINT           NULL CONSTRAINT fk_wf_holiday_removal_decider REFERENCES iam.fas_user (id),
    removal_decided_at   DATETIME2(3)     NULL,
    row_version          BIGINT           NOT NULL,
    CONSTRAINT ck_wf_holiday_sod CHECK (decided_by IS NULL OR decided_by <> proposed_by),
    CONSTRAINT ck_wf_holiday_removal_sod CHECK (removal_decided_by IS NULL OR removal_decided_by <> removal_requested_by)
);
-- one live entry per date
CREATE UNIQUE INDEX uq_wf_holiday_date ON wf.business_holiday (holiday_date) WHERE status IN ('PENDING_APPROVAL', 'APPROVED', 'REMOVAL_PENDING');

CREATE TABLE wf.office_hours (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_wf_office_hours PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_wf_office_hours_public UNIQUE,
    effective_from  DATE             NOT NULL,
    day_start       TIME(0)          NOT NULL,
    day_end         TIME(0)          NOT NULL,
    break_start     TIME(0)          NULL,
    break_end       TIME(0)          NULL,
    work_days       NVARCHAR(20)     NOT NULL,   -- ISO day numbers, 1 = Monday: '1,2,3,4,5'
    status          NVARCHAR(20)     NOT NULL CONSTRAINT ck_wf_office_hours_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    proposed_by     BIGINT           NULL CONSTRAINT fk_wf_office_hours_proposer REFERENCES iam.fas_user (id),  -- NULL only for the baseline
    proposed_at     DATETIME2(3)     NOT NULL,
    proposal_reason NVARCHAR(1000)   NOT NULL,
    decided_by      BIGINT           NULL CONSTRAINT fk_wf_office_hours_decider REFERENCES iam.fas_user (id),
    decided_at      DATETIME2(3)     NULL,
    decision_reason NVARCHAR(1000)   NULL,
    row_version     BIGINT           NOT NULL,
    CONSTRAINT ck_wf_office_hours_day CHECK (day_end > day_start),
    CONSTRAINT ck_wf_office_hours_break CHECK ((break_start IS NULL AND break_end IS NULL)
        OR (break_start IS NOT NULL AND break_end IS NOT NULL AND break_start > day_start AND break_end > break_start AND break_end < day_end)),
    CONSTRAINT ck_wf_office_hours_sod CHECK (decided_by IS NULL OR proposed_by IS NULL OR decided_by <> proposed_by)
);

-- Regular government office hours: 8:00 to 17:00 with a one-hour noon break, Monday to Friday (eight working hours a day,
-- forty a week). PCSO may change them through the calendar screen (maker-checker).
INSERT INTO wf.office_hours (public_id, effective_from, day_start, day_end, break_start, break_end, work_days, status, proposed_at,
                             proposal_reason, decided_at, decision_reason, row_version)
VALUES (NEWID(), '2026-01-01', '08:00', '17:00', '12:00', '13:00', '1,2,3,4,5', 'APPROVED', SYSUTCDATETIME(),
        N'Baseline seeded by migration V9_2: government office hours 8:00-17:00, noon break 12:00-13:00, Monday to Friday',
        SYSUTCDATETIME(), N'Baseline', 0);

-- 2. Reminders and escalation tiers -------------------------------------------------------------------------------
ALTER TABLE wf.workflow_step ADD reminder_percent INT NULL
    CONSTRAINT ck_wfs_reminder CHECK (reminder_percent IS NULL OR reminder_percent BETWEEN 10 AND 99);

CREATE TABLE wf.escalation_tier (
    id                BIGINT IDENTITY NOT NULL CONSTRAINT pk_wf_escalation_tier PRIMARY KEY,
    step_id           BIGINT          NOT NULL CONSTRAINT fk_wfet_step REFERENCES wf.workflow_step (id),
    tier_no           INT             NOT NULL CONSTRAINT ck_wfet_tier_no CHECK (tier_no BETWEEN 1 AND 5),
    after_hours       INT             NOT NULL CONSTRAINT ck_wfet_after CHECK (after_hours BETWEEN 1 AND 2160),   -- working hours after the task opened
    action            NVARCHAR(10)    NOT NULL CONSTRAINT ck_wfet_action CHECK (action IN ('NOTIFY', 'REASSIGN')),
    target_permission NVARCHAR(100)   NULL CONSTRAINT fk_wfet_permission REFERENCES iam.permission (code),
    target_user_id    BIGINT          NULL CONSTRAINT fk_wfet_user REFERENCES iam.fas_user (id),
    repeat_hours      INT             NULL CONSTRAINT ck_wfet_repeat CHECK (repeat_hours IS NULL OR repeat_hours BETWEEN 1 AND 720),
    CONSTRAINT uq_wfet_tier UNIQUE (step_id, tier_no),
    CONSTRAINT ck_wfet_target CHECK ((target_permission IS NOT NULL AND target_user_id IS NULL) OR (target_permission IS NULL AND target_user_id IS NOT NULL)),
    CONSTRAINT ck_wfet_repeat_notify CHECK (repeat_hours IS NULL OR action = 'NOTIFY')
);

ALTER TABLE wf.approval_task ADD
    sla_hours             INT           NULL,
    reminder_at           DATETIME2(3)  NULL,
    reminded_at           DATETIME2(3)  NULL,
    reassigned_permission NVARCHAR(100) NULL;
GO

CREATE INDEX ix_wft_reminder ON wf.approval_task (status, reminder_at) WHERE reminded_at IS NULL;

-- Every reminder, escalation at the due time and tier firing, once per task (the unique key is the claim across nodes).
CREATE TABLE wf.task_escalation (
    id                BIGINT IDENTITY NOT NULL CONSTRAINT pk_wf_task_escalation PRIMARY KEY,
    task_id           BIGINT          NOT NULL CONSTRAINT fk_wfte_task REFERENCES wf.approval_task (id),
    kind              NVARCHAR(10)    NOT NULL CONSTRAINT ck_wfte_kind CHECK (kind IN ('REMINDER', 'DUE', 'TIER')),
    tier_no           INT             NOT NULL,
    fire_no           INT             NOT NULL,
    action            NVARCHAR(10)    NOT NULL CONSTRAINT ck_wfte_action CHECK (action IN ('REMIND', 'ESCALATE', 'NOTIFY', 'REASSIGN')),
    target_permission NVARCHAR(100)   NULL,
    target_user_id    BIGINT          NULL,
    outcome           NVARCHAR(400)   NULL,
    fired_at          DATETIME2(3)    NOT NULL,
    CONSTRAINT uq_wfte_firing UNIQUE (task_id, kind, tier_no, fire_no)
);

-- 3. Permissions and roles ----------------------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('wf:calendar:manage', 'workflow', N'Propose holidays, work suspensions and office hours for SLA due times'),
    ('wf:calendar:approve', 'workflow', N'Approve or reject proposed holidays and office hours'),
    ('wf:report:read', 'workflow', N'Approval turnaround and SLA report'),
    ('wf:level:finance-head', 'workflow', N'Approve as Finance Head (a level of the approval matrix)'),
    ('wf:level:agm', 'workflow', N'Approve as Assistant General Manager (a level of the approval matrix)'),
    ('wf:level:gm', 'workflow', N'Approve as General Manager (a level of the approval matrix)'),
    ('chk:check:sign3', 'checkmanagement', N'Third signature on checks of the amounts that need one'),
    ('cash:pcf:approve', 'cashmanagement', N'Approve the setting up of petty cash funds');

INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES
    (NEWID(), 'AGM_CORPORATE', N'Assistant General Manager, Corporate Services', N'Approves at the AGM level of the approval matrix.', 1, 0),
    (NEWID(), 'GENERAL_MANAGER', N'General Manager', N'Approves at the General Manager level of the approval matrix.', 1, 0),
    (NEWID(), 'CHECK_SIGNATORY_3', N'Check Signatory (third)', N'Third signature on checks of the amounts that need one.', 1, 0);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('WORKFLOW_ADMIN', 'wf:calendar:manage'), ('WORKFLOW_ADMIN', 'wf:report:read'),
    ('WORKFLOW_APPROVER', 'wf:calendar:approve'), ('WORKFLOW_APPROVER', 'wf:report:read'),
    ('AUDITOR', 'wf:report:read'), ('CONTROLLER', 'wf:report:read'),
    ('CONTROLLER', 'wf:level:finance-head'), ('CONTROLLER', 'cash:pcf:approve'),
    ('AGM_CORPORATE', 'wf:level:agm'), ('AGM_CORPORATE', 'wf:report:read'), ('AGM_CORPORATE', 'wf:delegation:create'),
    ('AGM_CORPORATE', 'ap:dv:read'), ('AGM_CORPORATE', 'chk:check:read'),
    ('GENERAL_MANAGER', 'wf:level:gm'), ('GENERAL_MANAGER', 'wf:report:read'), ('GENERAL_MANAGER', 'wf:delegation:create'),
    ('GENERAL_MANAGER', 'ap:dv:read'), ('GENERAL_MANAGER', 'chk:check:read'),
    ('CHECK_SIGNATORY_3', 'chk:check:read'), ('CHECK_SIGNATORY_3', 'chk:check:sign3'), ('CHECK_SIGNATORY_3', 'ap:dv:read')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);

INSERT INTO iam.sod_conflict (rule_code, role_a_id, role_b_id, description)
SELECT 'SOD-04', CASE WHEN a.id < b.id THEN a.id ELSE b.id END, CASE WHEN a.id < b.id THEN b.id ELSE a.id END,
       N'Check preparer and check signatory cannot be the same person'
FROM iam.role a, iam.role b WHERE a.code = 'CHECK_PREPARER' AND b.code = 'CHECK_SIGNATORY_3';

-- 4. Documents now approved through the engine ------------------------------------------------------------------------
ALTER TABLE cash.petty_cash_fund DROP CONSTRAINT ck_pcf_status;
ALTER TABLE cash.petty_cash_fund ADD CONSTRAINT ck_pcf_status CHECK (status IN ('PENDING', 'ACTIVE', 'REJECTED', 'CLOSED'));
ALTER TABLE cash.petty_cash_fund ADD
    approved_by BIGINT       NULL CONSTRAINT fk_pcf_approver REFERENCES iam.fas_user (id),
    approved_at DATETIME2(3) NULL;

ALTER TABLE chk.[check] ADD
    signed3_by BIGINT       NULL CONSTRAINT fk_check_signed3 REFERENCES iam.fas_user (id),
    signed3_at DATETIME2(3) NULL;

ALTER TABLE rpt.grant_award DROP CONSTRAINT ck_grant_status;
ALTER TABLE rpt.grant_award ADD CONSTRAINT ck_grant_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
ALTER TABLE rpt.grant_recognition DROP CONSTRAINT ck_grant_rec_status;
ALTER TABLE rpt.grant_recognition ADD CONSTRAINT ck_grant_rec_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
ALTER TABLE rpt.leave_accrual DROP CONSTRAINT ck_leave_accrual_status;
ALTER TABLE rpt.leave_accrual ADD CONSTRAINT ck_leave_accrual_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
ALTER TABLE rpt.income_tax DROP CONSTRAINT ck_income_tax_status;
ALTER TABLE rpt.income_tax ADD CONSTRAINT ck_income_tax_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
GO

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'CHK_SIGN', N'Check signing', N'The signatures on a check: countersignature, principal signature and, above the amount PCSO sets, a third signatory (TOR 10.1.6, 15.17)', 0),
    (NEWID(), 'CASH_PETTY_FUND', N'Petty cash fund', N'Setting up a petty cash fund (imprest amount, custodian, GL account)', 0),
    (NEWID(), 'RPT_GRANT', N'Grant received', N'A government grant or donation received with conditions, held as deferred income (PAS 20)', 0),
    (NEWID(), 'RPT_GRANT_INCOME', N'Grant income', N'Part of a grant taken to income as its conditions are met (PAS 20)', 0),
    (NEWID(), 'RPT_LEAVE_ACCRUAL', N'Leave accrual', N'The accrued leave credits adjustment (PAS 19)', 0),
    (NEWID(), 'RPT_INCOME_TAX', N'Income tax', N'The current and deferred income tax of a year and fund (PAS 12)', 0),
    (NEWID(), 'RPT_DISCLOSURE', N'Disclosure', N'Provisions, contingencies, related parties and events after the reporting period (PAS 37, 24, 10)', 0),
    (NEWID(), 'RPT_NOTE', N'Statement note', N'A note to the financial statements', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V9_2',
       SYSUTCDATETIME(), N'Baseline: the approval these documents already had', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('CHK_SIGN', 'CASH_PETTY_FUND', 'RPT_GRANT', 'RPT_GRANT_INCOME', 'RPT_LEAVE_ACCRUAL', 'RPT_INCOME_TAX', 'RPT_DISCLOSURE', 'RPT_NOTE');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, s.step_no, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('CHK_SIGN', 1, N'Countersignature', 'chk:check:sign1'),
             ('CHK_SIGN', 2, N'Principal signature', 'chk:check:sign2'),
             ('CASH_PETTY_FUND', 1, N'Finance Head approval', 'cash:pcf:approve'),
             ('RPT_GRANT', 1, N'Controller approval', 'rpt:statement:approve'),
             ('RPT_GRANT_INCOME', 1, N'Controller approval', 'rpt:statement:approve'),
             ('RPT_LEAVE_ACCRUAL', 1, N'Controller approval', 'rpt:statement:approve'),
             ('RPT_INCOME_TAX', 1, N'Controller approval', 'rpt:statement:approve'),
             ('RPT_DISCLOSURE', 1, N'Controller approval', 'rpt:statement:approve'),
             ('RPT_NOTE', 1, N'Controller approval', 'rpt:statement:approve')) AS s (document_type, step_no, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
GO

-- 5. The baseline approval matrix, proposed for PCSO's approval (CL-016; docs/phase1/approval-matrix.md) ---------------
-- Demo values: amount bands, levels and hours are PCSO's to set; the SLA hours follow the ARTA (RA 11032) processing
-- times as working hours (8 a day). A version without a proposer may be approved by any Workflow Approver.
INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason, row_version)
SELECT NEWID(), d.id, (SELECT MAX(x.version_no) + 1 FROM wf.workflow_version x WHERE x.definition_id = d.id), '2027-01-01', 'PENDING_APPROVAL',
       SYSUTCDATETIME(), N'Baseline approval matrix proposed by migration V9_2 for PCSO''s approval (CL-016): demo amount bands, levels, SLA hours and escalation roles', 0
FROM wf.workflow_definition d
WHERE d.document_type IN ('AP_DV', 'AP_RFP', 'PROC_PR', 'PROC_PO', 'CASH_FUND_TRANSFER', 'ACCT_JOURNAL', 'BILL_CANCEL', 'CHK_SIGN', 'CASH_PETTY_FUND',
                          'RPT_GRANT', 'RPT_GRANT_INCOME', 'RPT_LEAVE_ACCRUAL', 'RPT_INCOME_TAX', 'RPT_DISCLOSURE', 'RPT_NOTE');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission, min_amount, sla_hours, escalation_permission, reminder_percent)
SELECT v.id, s.step_no, s.step_name, s.permission, s.min_amount, s.sla_hours, s.escalation, s.reminder
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES
    ('AP_DV', 1, N'Accounting certification (Box B)', 'ap:dv:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('AP_DV', 2, N'Finance Head approval', 'wf:level:finance-head', 500000.00, 16, 'wf:level:agm', 75),
    ('AP_DV', 3, N'AGM, Corporate Services approval', 'wf:level:agm', 5000000.00, 24, 'wf:level:gm', 75),
    ('AP_DV', 4, N'General Manager approval (Box C)', 'wf:level:gm', 20000000.00, 24, NULL, 75),
    ('AP_RFP', 1, N'Department approval', 'ap:rfp:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('AP_RFP', 2, N'Finance Head approval', 'wf:level:finance-head', 1000000.00, 16, 'wf:level:agm', 75),
    ('PROC_PR', 1, N'PR approval', 'proc:pr:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('PROC_PR', 2, N'Finance Head approval', 'wf:level:finance-head', 1000000.00, 16, 'wf:level:agm', 75),
    ('PROC_PR', 3, N'AGM, Corporate Services approval', 'wf:level:agm', 10000000.00, 24, 'wf:level:gm', 75),
    ('PROC_PO', 1, N'PO approval', 'proc:po:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('PROC_PO', 2, N'Finance Head approval', 'wf:level:finance-head', 1000000.00, 16, 'wf:level:agm', 75),
    ('PROC_PO', 3, N'AGM, Corporate Services approval', 'wf:level:agm', 5000000.00, 24, 'wf:level:gm', 75),
    ('PROC_PO', 4, N'General Manager approval', 'wf:level:gm', 50000000.00, 24, NULL, 75),
    ('CASH_FUND_TRANSFER', 1, N'Treasurer approval', 'cash:transfer:approve', NULL, 8, 'wf:level:finance-head', 75),
    ('CASH_FUND_TRANSFER', 2, N'Finance Head approval', 'wf:level:finance-head', 10000000.00, 8, 'wf:level:gm', 75),
    ('CASH_FUND_TRANSFER', 3, N'General Manager approval', 'wf:level:gm', 100000000.00, 16, NULL, 75),
    ('ACCT_JOURNAL', 1, N'Accounting review', 'acct:journal:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('ACCT_JOURNAL', 2, N'Finance Head approval', 'wf:level:finance-head', 1000000.00, 16, NULL, 75),
    ('BILL_CANCEL', 1, N'Cancellation approval', 'bill:cancel:approve', NULL, 16, 'wf:level:finance-head', 75),
    ('BILL_CANCEL', 2, N'Finance Head approval', 'wf:level:finance-head', 1000000.00, 16, NULL, 75),
    ('CHK_SIGN', 1, N'Countersignature', 'chk:check:sign1', NULL, 8, NULL, 75),
    ('CHK_SIGN', 2, N'Principal signature', 'chk:check:sign2', NULL, 8, NULL, 75),
    ('CHK_SIGN', 3, N'Third signatory', 'chk:check:sign3', 5000000.00, 8, NULL, 75),
    ('CASH_PETTY_FUND', 1, N'Finance Head approval', 'cash:pcf:approve', NULL, 24, NULL, 75),
    ('RPT_GRANT', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75),
    ('RPT_GRANT_INCOME', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75),
    ('RPT_LEAVE_ACCRUAL', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75),
    ('RPT_INCOME_TAX', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75),
    ('RPT_DISCLOSURE', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75),
    ('RPT_NOTE', 1, N'Controller approval', 'rpt:statement:approve', NULL, 24, NULL, 75)
) AS s (document_type, step_no, step_name, permission, min_amount, sla_hours, escalation, reminder)
  ON s.document_type = d.document_type
WHERE v.status = 'PENDING_APPROVAL' AND v.effective_from = '2027-01-01' AND v.proposed_by IS NULL;

INSERT INTO wf.escalation_tier (step_id, tier_no, after_hours, action, target_permission, repeat_hours)
SELECT st.id, t.tier_no, t.after_hours, t.action, t.target, t.repeat_hours
FROM wf.workflow_step st
JOIN wf.workflow_version v ON v.id = st.version_id
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES
    ('AP_DV', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('AP_DV', 1, 2, 32, 'REASSIGN', 'wf:level:finance-head', NULL),
    ('AP_DV', 2, 1, 24, 'NOTIFY', 'wf:level:gm', NULL),
    ('AP_DV', 3, 1, 32, 'NOTIFY', 'wf:level:gm', 8),
    ('AP_DV', 4, 1, 32, 'NOTIFY', 'wf:task:reassign', 8),
    ('AP_RFP', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('PROC_PR', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('PROC_PO', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('PROC_PO', 2, 1, 24, 'NOTIFY', 'wf:level:gm', NULL),
    ('CASH_FUND_TRANSFER', 1, 1, 12, 'NOTIFY', 'wf:task:reassign', 4),
    ('ACCT_JOURNAL', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('BILL_CANCEL', 1, 1, 24, 'NOTIFY', 'wf:task:reassign', 8),
    ('CHK_SIGN', 1, 1, 12, 'NOTIFY', 'wf:task:reassign', 4),
    ('CHK_SIGN', 2, 1, 12, 'NOTIFY', 'wf:task:reassign', 4),
    ('CHK_SIGN', 3, 1, 12, 'NOTIFY', 'wf:task:reassign', 4),
    ('CASH_PETTY_FUND', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_GRANT', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_GRANT_INCOME', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_LEAVE_ACCRUAL', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_INCOME_TAX', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_DISCLOSURE', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8),
    ('RPT_NOTE', 1, 1, 32, 'NOTIFY', 'wf:level:agm', 8)
) AS t (document_type, step_no, tier_no, after_hours, action, target, repeat_hours)
  ON t.document_type = d.document_type AND t.step_no = st.step_no
WHERE v.status = 'PENDING_APPROVAL' AND v.effective_from = '2027-01-01' AND v.proposed_by IS NULL;
