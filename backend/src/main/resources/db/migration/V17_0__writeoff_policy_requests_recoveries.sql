-- Increment 160 (2026-12-12): editable write-off policy (TOR 25.1.20-25.1.21; COA Circular No. 2016-005 as amended by
-- COA Circular No. 2023-008; recovery per COA Circular No. 2022-001).
-- The policy is the approved, effective-dated setting ar.writeoff-policy (maker-checker like every setting): eligibility
-- per kind of debtor (minimum age, years without movement, grounds, accounts), the documents each ground needs, amount
-- bands with the approving authority and the internal approval levels, and the booking (allowance or direct). A
-- write-off request is checked against it, lists what is missing, routes by band through the workflow
-- AR_WRITE_OFF_REQUEST (levels by amount), waits for the COA decision when the band's authority is outside PCSO, then
-- posts. A recovery of a written-off account reinstates it and records the collection after approval
-- (AR_WRITE_OFF_RECOVERY). The older ar.writeoff-threshold keeps working for residual balances; the policy's residual
-- limit replaces it when set.

-- 1. The setting -----------------------------------------------------------------------------------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ar.writeoff-policy', N'Write-off policy for receivables (COA Circular No. 2016-005): JSON {basis, residualLimit, method (ALLOWANCE or DIRECT), documentKinds[{code, name}], grounds[{code, name, documents[], maxAmount}], types[{type, enabled, minAgeYears, minAgeDays, dormantYears, grounds[], accounts[]}], bands[{upTo, authority, external, steps[]}]}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 2. Permissions and approval routes ----------------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('ar:writeoff:certify', 'accountsreceivable', N'Certify write-off requests (Chief Accountant level) and record the COA decision on them'),
    ('ar:writeoff:legal', 'accountsreceivable', N'Review write-off requests for the legal grounds'),
    ('ar:writeoff:authorize', 'accountsreceivable', N'Approve write-off requests as head of the agency');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('CHIEF_ACCOUNTANT', 'ar:writeoff:certify'), ('LEGAL_COLLECTION_OFFICER', 'ar:writeoff:legal'), ('GENERAL_MANAGER', 'ar:writeoff:authorize'),
    ('GENERAL_MANAGER', 'ar:agent:read')) m (code, p)
    ON m.code = r.code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'AR_WRITE_OFF_REQUEST', N'Write-off of receivables', N'Write-off of dormant receivables under the approved write-off policy, levels by amount band (COA Circular No. 2016-005)', 0),
    (NEWID(), 'AR_WRITE_OFF_RECOVERY', N'Recovery of a written-off account', N'Reinstatement and collection of a receivable written off before (COA Circular No. 2022-001)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V17_0',
       SYSUTCDATETIME(), N'Baseline: the levels of the placeholder write-off policy bands (demo, for PCSO to confirm)', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('AR_WRITE_OFF_REQUEST', 'AR_WRITE_OFF_RECOVERY');

-- Up to P100,000: AR Supervisor and Chief Accountant; above it also Legal and the General Manager (amounts in 4 decimals).
INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission, min_amount)
SELECT v.id, s.step_no, s.step_name, s.permission, s.min_amount
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('AR_WRITE_OFF_REQUEST', 1, N'AR Supervisor review', 'ar:writeoff:approve', CAST(NULL AS DECIMAL(19,4))),
             ('AR_WRITE_OFF_REQUEST', 2, N'Chief Accountant certification', 'ar:writeoff:certify', NULL),
             ('AR_WRITE_OFF_REQUEST', 3, N'Legal review', 'ar:writeoff:legal', 100000.0001),
             ('AR_WRITE_OFF_REQUEST', 4, N'General Manager approval', 'ar:writeoff:authorize', 100000.0001),
             ('AR_WRITE_OFF_RECOVERY', 1, N'AR Supervisor approval', 'ar:writeoff:approve', NULL)) s (document_type, step_no, step_name, permission, min_amount)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;
GO

-- 3. Write-off requests -----------------------------------------------------------------------------------------------
-- A request to write off one debtor's receivables under the approved write-off policy: drafted (supporting documents are
-- filed with it), checked against the policy and submitted; approved through the levels of its amount band; then the COA
-- decision recorded when the band's authority is outside PCSO; then posted.
CREATE TABLE ar.writeoff_request (
    id                 BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_writeoff_request PRIMARY KEY,
    public_id          UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ar_wor_public UNIQUE,
    request_no         NVARCHAR(30)     NOT NULL CONSTRAINT uq_ar_wor_no UNIQUE, -- WOR-<year>-<4-digit sequence>
    debtor_type        NVARCHAR(10)     NOT NULL CONSTRAINT ck_ar_wor_type CHECK (debtor_type IN ('AGENT', 'EMPLOYEE', 'CUSTOMER', 'OTHER')), -- kind of debtor (policy rules per kind)
    agent_id           BIGINT           NULL CONSTRAINT fk_ar_wor_agent REFERENCES ar.agent (id), -- the agent, for agents (their open receivables are the lines)
    party_ref          NVARCHAR(100)    NOT NULL, -- agency code, employee number, customer number or the other debtor's identifier (subsidiary ledger reference)
    party_name         NVARCHAR(300)    NOT NULL, -- the debtor's name as printed on the request
    org_unit_id        BIGINT           NOT NULL CONSTRAINT fk_ar_wor_unit REFERENCES org.org_unit (id), -- office whose books carry the receivables (approver scope, journal office)
    ground             NVARCHAR(20)     NOT NULL CONSTRAINT ck_ar_wor_ground CHECK (ground IN ('PRESCRIBED', 'DECEASED', 'INSOLVENT', 'CANNOT_LOCATE', 'NO_DOCUMENTS', 'UNECONOMICAL')), -- ground for the write-off
    reason             NVARCHAR(2000)   NOT NULL, -- the facts supporting the ground (efforts to collect, findings)
    amount             DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ar_wor_amount CHECK (amount >= 0), -- total of the lines
    method             NVARCHAR(10)     NULL CONSTRAINT ck_ar_wor_method CHECK (method IS NULL OR method IN ('ALLOWANCE', 'DIRECT')), -- booking under the policy at submission
    policy_version_id  UNIQUEIDENTIFIER NULL, -- the approved ar.writeoff-policy version it was checked against at submission
    band_no            INT              NULL, -- the policy's amount band (1 = smallest)
    band_authority     NVARCHAR(300)    NULL, -- the band's approving authority
    band_external      BIT              NULL, -- whether that authority is outside PCSO (COA): the COA decision is recorded before posting
    status             NVARCHAR(20)     NOT NULL CONSTRAINT ck_ar_wor_status CHECK (status IN ('DRAFT', 'PENDING', 'AWAITING_COA', 'POSTED', 'REJECTED', 'COA_DENIED', 'WITHDRAWN')), -- where it stands
    last_check         NVARCHAR(4000)   NULL, -- what the policy check found missing when submission was last refused
    refused_at         DATETIME2(3)     NULL, -- when submission was last refused
    external_ref       NVARCHAR(100)    NULL, -- COA decision reference (letter or indorsement number)
    external_date      DATE             NULL, -- date of the COA decision
    external_by        BIGINT           NULL CONSTRAINT fk_ar_wor_external_by REFERENCES iam.fas_user (id), -- who recorded the COA decision
    journal_id         UNIQUEIDENTIFIER NULL, -- the write-off journal once posted
    posted_on          DATE             NULL, -- its posting date
    recovered_amount   DECIMAL(19,4)    NOT NULL CONSTRAINT df_ar_wor_recovered DEFAULT 0, -- total of posted recoveries
    requested_by       BIGINT           NOT NULL CONSTRAINT fk_ar_wor_requested_by REFERENCES iam.fas_user (id), -- who drafted it
    requested_at       DATETIME2(3)     NOT NULL, -- when
    submitted_at       DATETIME2(3)     NULL, -- when submitted for approval
    decided_by         BIGINT           NULL CONSTRAINT fk_ar_wor_decided_by REFERENCES iam.fas_user (id), -- last approver or refuser
    decided_at         DATETIME2(3)     NULL, -- when
    decision_note      NVARCHAR(1000)   NULL, -- reason of a refusal, withdrawal or COA denial
    row_version        BIGINT           NOT NULL,
    CONSTRAINT ck_ar_wor_agent CHECK ((debtor_type = 'AGENT' AND agent_id IS NOT NULL) OR (debtor_type <> 'AGENT' AND agent_id IS NULL)),
    CONSTRAINT ck_ar_wor_recovered CHECK (recovered_amount >= 0 AND recovered_amount <= amount)
);
CREATE INDEX ix_ar_wor_status ON ar.writeoff_request (status, requested_at DESC);
CREATE INDEX ix_ar_wor_party ON ar.writeoff_request (debtor_type, party_ref);

-- One receivable written off by a request: an agent's open receivable (copied from it), or a receivable of another
-- debtor entered with its account, dates and amount.
CREATE TABLE ar.writeoff_request_line (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_writeoff_request_line PRIMARY KEY,
    request_id        BIGINT           NOT NULL CONSTRAINT fk_ar_worl_request REFERENCES ar.writeoff_request (id), -- the request
    line_no           INT              NOT NULL, -- order on the request and the schedule
    receivable_id     BIGINT           NULL CONSTRAINT fk_ar_worl_receivable REFERENCES ar.receivable (id), -- the agent's receivable, for agents
    reference         NVARCHAR(100)    NOT NULL, -- source document (sales date and game, invoice, cash advance number ...)
    description       NVARCHAR(300)    NULL, -- particulars
    fund_code         NVARCHAR(30)     NOT NULL CONSTRAINT fk_ar_worl_fund REFERENCES org.fund (code), -- fund whose books carry it
    category          NVARCHAR(30)     NULL, -- revenue category of an agent's receivable (posting-rule subtype)
    account_code      NVARCHAR(50)     NOT NULL, -- receivable account credited (agents: from the SALES/RECEIVABLE posting rule)
    incurred_on       DATE             NOT NULL, -- when the receivable arose (age)
    last_movement_on  DATE             NULL, -- last collection or other movement (dormancy); null = none since it arose
    amount            DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ar_worl_amount CHECK (amount > 0), -- amount written off
    CONSTRAINT uq_ar_worl_no UNIQUE (request_id, line_no)
);
CREATE INDEX ix_ar_worl_receivable ON ar.writeoff_request_line (receivable_id) WHERE receivable_id IS NOT NULL;

-- A recovery of a written-off account (COA Circular No. 2022-001): the amount collected is reinstated (Dr receivable,
-- Cr allowance or recovery income) and collected (Dr cash, Cr receivable) in one journal, after approval.
CREATE TABLE ar.writeoff_recovery (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_writeoff_recovery PRIMARY KEY,
    public_id      UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_ar_worc_public UNIQUE,
    request_id     BIGINT           NOT NULL CONSTRAINT fk_ar_worc_request REFERENCES ar.writeoff_request (id), -- the posted write-off recovered
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ar_worc_amount CHECK (amount > 0), -- amount collected
    recovered_on   DATE             NOT NULL, -- date of the collection (journal date)
    receipt_ref    NVARCHAR(60)     NOT NULL, -- official receipt or bank reference of the collection
    note           NVARCHAR(1000)   NULL, -- how it was recovered
    status         NVARCHAR(10)     NOT NULL CONSTRAINT ck_ar_worc_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED', 'WITHDRAWN')), -- where it stands
    journal_id     UNIQUEIDENTIFIER NULL, -- the reinstatement and collection journal once posted
    requested_by   BIGINT           NOT NULL CONSTRAINT fk_ar_worc_requested_by REFERENCES iam.fas_user (id), -- who recorded it
    requested_at   DATETIME2(3)     NOT NULL, -- when
    decided_by     BIGINT           NULL CONSTRAINT fk_ar_worc_decided_by REFERENCES iam.fas_user (id), -- approver or refuser
    decided_at     DATETIME2(3)     NULL, -- when
    row_version    BIGINT           NOT NULL
);
CREATE INDEX ix_ar_worc_request ON ar.writeoff_recovery (request_id, status);
GO
