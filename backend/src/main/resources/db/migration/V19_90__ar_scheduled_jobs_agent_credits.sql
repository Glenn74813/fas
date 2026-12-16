-- AR automation (process inventory §3, §6 item 7; 2026-12-16): the steps that were manual now also run as daily jobs.
--   * overdue penalties are assessed every day (TOR 25.1.11) under the approved ar.penalty-rules;
--   * dunning letters are drafted every week (TOR 25.1.17); release still needs AR_LETTER_RELEASE (TOR 25.1.18);
--   * advance sales are recognised every evening after the day's draws (TOR 19.5, 20.3; no table needed: the job takes
--     only lines not yet recognised, under a row lock);
--   * an agent's credit from excess remittances is applied to the agent's later dues (CL-068c): Dr REMITTANCE/AGENT_CREDIT
--     / Cr SALES/RECEIVABLE, the cash moving between the funds' untransferred collections when the funds differ.
-- A job runs at most once per business day: it claims the day in ar.scheduled_run first (several application nodes run
-- the same schedule), and a failed day may be claimed again.

-- 1. Runs of the AR jobs --------------------------------------------------------------------------------------------------
-- One row per job and business day: the claim that keeps a second node (or a second firing) from running it again.
CREATE TABLE ar.scheduled_run (
    job          NVARCHAR(30)     NOT NULL CONSTRAINT ck_ar_sr_job CHECK (job IN ('PENALTIES', 'DUNNING_AGENT', 'DUNNING_EMPLOYEE', 'AGENT_CREDITS')), -- the job: penalty assessment, dunning letters to agents or to employees, agent credits
    run_date     DATE             NOT NULL, -- the business day the job ran for
    outcome      NVARCHAR(10)     NOT NULL CONSTRAINT ck_ar_sr_outcome CHECK (outcome IN ('RUNNING', 'DONE', 'NOTHING', 'FAILED')), -- running, done (something made or posted), nothing to do, or failed (claimed again at the next firing)
    started_at   DATETIME2(3)     NOT NULL, -- when the run started (UTC)
    finished_at  DATETIME2(3)     NULL, -- when it ended (UTC)
    items        INT              NULL, -- what it made: penalties charged, letters drafted, or credit applications
    amount       DECIMAL(19,4)    NULL, -- their total in pesos
    reference    NVARCHAR(100)    NULL, -- the journal or letter batch it made (public id), if one
    detail       NVARCHAR(1000)   NULL, -- why it failed, or what it did
    CONSTRAINT pk_ar_scheduled_run PRIMARY KEY (job, run_date)
);
GO

-- 2. Agent credits applied to later dues (CL-068c) ----------------------------------------------------------------------
-- One part of an excess remittance kept as the agent's credit, applied to one of the agent's open receivables.
CREATE TABLE ar.agent_credit_application (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_agent_credit_application PRIMARY KEY,
    agent_id       BIGINT           NOT NULL CONSTRAINT fk_ar_aca_agent REFERENCES ar.agent (id), -- the agent
    remittance_id  BIGINT           NOT NULL CONSTRAINT fk_ar_aca_remittance REFERENCES ar.remittance (id), -- the excess remittance the credit came from
    receivable_id  BIGINT           NOT NULL CONSTRAINT fk_ar_aca_receivable REFERENCES ar.receivable (id), -- the due it paid
    credit_fund    NVARCHAR(30)     NOT NULL, -- the fund that held the credit (the rule's excess fund)
    fund_code      NVARCHAR(30)     NOT NULL, -- the fund of the due paid
    amount         DECIMAL(19,4)    NOT NULL CONSTRAINT ck_ar_aca_amount CHECK (amount > 0), -- pesos applied
    applied_on     DATE             NOT NULL, -- the posting date
    run_ref        UNIQUEIDENTIFIER NOT NULL, -- the application run of the agent: one journal (source AGENT_CREDIT, this reference)
    journal_id     UNIQUEIDENTIFIER NOT NULL, -- the journal posted
    applied_by     BIGINT           NULL CONSTRAINT fk_ar_aca_user REFERENCES iam.fas_user (id), -- who applied it; empty for the daily job
    applied_at     DATETIME2(3)     NOT NULL -- when (UTC)
);
CREATE INDEX ix_ar_aca_remittance ON ar.agent_credit_application (remittance_id);
CREATE INDEX ix_ar_aca_agent ON ar.agent_credit_application (agent_id, applied_on);
GO

-- 3. Letter batches drafted by the weekly job have no user as their maker ----------------------------------------------
ALTER TABLE ar.letter_batch ALTER COLUMN created_by BIGINT NULL;
ALTER TABLE ar.letter_batch ADD generated_by NVARCHAR(30) NULL; -- SCHEDULE when the weekly dunning job drafted the batch; empty when a user did
GO

-- 4. A penalty is charged once per rule and sales receivable, also when the daily job and a by-hand assessment overlap ----
CREATE UNIQUE INDEX uq_ar_rcv_penalty ON ar.receivable (source_type, source_ref) WHERE source_type = 'PENALTY';
GO
