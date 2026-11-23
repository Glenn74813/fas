-- Phase 2: year-end closing and recurring journals (TOR 5.3; MP-5.4-01, MP-5.5-04).

ALTER TABLE acct.fiscal_year ADD
    closed_at          DATETIME2(3) NULL,
    closed_by          BIGINT       NULL,
    closing_journal_id BIGINT       NULL CONSTRAINT fk_fy_closing_journal REFERENCES acct.journal (id);
GO

-- Year-end closing requests: applied (closing journal posted) only after approval.
CREATE TABLE acct.year_end_request (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_year_end_request PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_year_end_public UNIQUE,
    year_no      INT              NOT NULL,
    status       NVARCHAR(20)     NOT NULL CONSTRAINT ck_yer_status CHECK (status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'WITHDRAWN')),
    reason       NVARCHAR(1000)   NOT NULL,
    requested_by BIGINT           NOT NULL CONSTRAINT fk_yer_requester REFERENCES iam.fas_user (id),
    requested_at DATETIME2(3)     NOT NULL,
    decided_by   BIGINT           NULL,
    decided_at   DATETIME2(3)     NULL,
    row_version  BIGINT           NOT NULL,
    CONSTRAINT ck_yer_sod CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

-- Recurring journal templates (TOR 4.5 copy, MP-5.4-01 recurring): each run creates a draft for its owner, which is
-- then reviewed, submitted and approved like any manual journal.
CREATE TABLE acct.recurring_journal (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_recurring_journal PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_recurring_public UNIQUE,
    name          NVARCHAR(200)    NOT NULL,
    description   NVARCHAR(2000)   NOT NULL,
    owner_id      BIGINT           NOT NULL CONSTRAINT fk_rj_owner REFERENCES iam.fas_user (id),
    frequency     NVARCHAR(10)     NOT NULL CONSTRAINT ck_rj_frequency CHECK (frequency IN ('MONTHLY', 'QUARTERLY', 'ANNUALLY')),
    next_run_date DATE             NOT NULL,
    end_date      DATE             NULL,
    active        BIT              NOT NULL,
    lines_json    NVARCHAR(MAX)    NOT NULL,
    last_journal_id BIGINT         NULL CONSTRAINT fk_rj_last REFERENCES acct.journal (id),
    created_at    DATETIME2(3)     NOT NULL,
    row_version   BIGINT           NOT NULL
);
CREATE INDEX ix_rj_due ON acct.recurring_journal (active, next_run_date);
GO

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'ACCT_YEAR_END', N'Year-end closing', N'Closing income and expense of a fiscal year into equity', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V2_3',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'ACCT_YEAR_END';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Controller approval', 'acct:period:reopen'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'ACCT_YEAR_END' AND v.version_no = 1;

-- The equity account that receives each year's net result (e.g. accumulated surplus/deficit). A PCSO/COA decision
-- (CL-010); not seeded, and year-end closing fails with a clear message until a value is approved.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('accounting.year-end-equity-account', N'Equity account code that receives the year''s net income/expense at year-end closing',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);
