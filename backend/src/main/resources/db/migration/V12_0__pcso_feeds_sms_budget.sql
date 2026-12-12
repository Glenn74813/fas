-- Increment 100: connectors to PCSO's own systems (TOR 9.1, 27.3.1, 27.3.2; CL-033, CL-034, CL-047) and the SMS budget
-- (TOR 8.2; CL-041), built as demos until PCSO supplies the interface specifications; PCSO may replace every value.
-- 1. Three inbound feeds: the Charity Services Information System (approved guarantee letters become vouchers payable
--    to hospitals and claimants), the HR information system (payroll register, remittances, employee master become
--    journals for approval) and the lottery sales system (daily sales per game, outlet and draw, commissions and prizes
--    become sales and prize uploads, which post the receivables and the fund split). Each feed is pulled on schedule or on
--    demand, through the same adapter whether the source is the built-in simulator or the system's own endpoint.
-- 2. Every run with its control figures and reconciliation; every record once (idempotency by the sender's key), with
--    the rejected records kept in a queue until corrected, retried or closed with a reason.
-- 3. SMS: a monthly budget in pesos with its own alert, beside the segment quota.

-- 1. Feeds --------------------------------------------------------------------------------------------------------
-- An inbound feed from another PCSO system: where it is pulled from, in which format, when, and as which account.
CREATE TABLE intg.pcso_feed (
    code               NVARCHAR(20)  NOT NULL CONSTRAINT pk_pcso_feed PRIMARY KEY, -- CSIS, HRIS or LOTTERY
    name               NVARCHAR(200) NOT NULL, -- the feed as shown on screen
    system_name        NVARCHAR(200) NOT NULL, -- the PCSO system that sends it
    source_kind        NVARCHAR(10)  NOT NULL CONSTRAINT ck_pcso_feed_source CHECK (source_kind IN ('SIMULATOR', 'HTTP')), -- SIMULATOR: the built-in demo endpoint; HTTP: the system's own endpoint
    endpoint_url       NVARCHAR(500) NULL, -- HTTPS address of the system's endpoint (HTTP source); its key is in the server environment
    message_format     NVARCHAR(4)   NOT NULL CONSTRAINT ck_pcso_feed_format CHECK (message_format IN ('JSON', 'CSV')), -- format of the messages pulled
    enabled            BIT           NOT NULL CONSTRAINT df_pcso_feed_enabled DEFAULT 0, -- 1: pulled on schedule
    pull_time          TIME(0)       NOT NULL, -- Philippine time of the daily scheduled pull
    lookback_days      INT           NOT NULL CONSTRAINT ck_pcso_feed_lookback CHECK (lookback_days BETWEEN 1 AND 31), -- how many past business days a scheduled pull catches up
    run_as_user_id     BIGINT        NULL CONSTRAINT fk_pcso_feed_run_as REFERENCES iam.fas_user (id), -- the account whose permissions post the records (the uploader or preparer of record)
    last_business_date DATE          NULL, -- latest business date pulled
    last_run_at        DATETIME2(3)  NULL, -- UTC, when the feed last ran
    updated_by         BIGINT        NULL CONSTRAINT fk_pcso_feed_updated_by REFERENCES iam.fas_user (id), -- who last changed the settings
    updated_at         DATETIME2(3)  NOT NULL, -- UTC, when the settings last changed
    row_version        BIGINT        NOT NULL CONSTRAINT df_pcso_feed_rv DEFAULT 0, -- optimistic lock
    CONSTRAINT ck_pcso_feed_code CHECK (code IN ('CSIS', 'HRIS', 'LOTTERY')),
    CONSTRAINT ck_pcso_feed_http CHECK (source_kind <> 'HTTP' OR endpoint_url IS NOT NULL)
);
GO

-- One pull of a feed for a business date: the message received, its control figures and how they reconciled.
CREATE TABLE intg.pcso_feed_run (
    id                  BIGINT IDENTITY  NOT NULL CONSTRAINT pk_pcso_feed_run PRIMARY KEY, -- internal key
    public_id           UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcso_feed_run_public UNIQUE, -- key used by the API
    feed_code           NVARCHAR(20)     NOT NULL CONSTRAINT fk_pcso_feed_run_feed REFERENCES intg.pcso_feed (code), -- the feed
    trigger_kind        NVARCHAR(10)     NOT NULL CONSTRAINT ck_pcso_feed_run_trigger CHECK (trigger_kind IN ('SCHEDULED', 'ON_DEMAND', 'RETRY')), -- what started it
    business_date       DATE             NULL, -- the business date pulled (none for a retry of rejected records)
    message_id          NVARCHAR(100)    NULL, -- the sender's message ID
    started_at          DATETIME2(3)     NOT NULL, -- UTC
    finished_at         DATETIME2(3)     NULL, -- UTC
    status              NVARCHAR(12)     NOT NULL CONSTRAINT ck_pcso_feed_run_status CHECK (status IN ('RUNNING', 'COMPLETED', 'REJECTIONS', 'FAILED')), -- REJECTIONS: completed with rejected records
    declared_count      INT              NULL, -- record count the sender declared
    declared_total      DECIMAL(19, 4)   NULL, -- amount total the sender declared
    received_count      INT              NOT NULL CONSTRAINT df_pcso_feed_run_rc DEFAULT 0, -- records in the message
    received_total      DECIMAL(19, 4)   NOT NULL CONSTRAINT df_pcso_feed_run_rt DEFAULT 0, -- their amount total
    posted_count        INT              NOT NULL CONSTRAINT df_pcso_feed_run_pc DEFAULT 0, -- records handed to the modules (or recorded)
    posted_total        DECIMAL(19, 4)   NOT NULL CONSTRAINT df_pcso_feed_run_pt DEFAULT 0, -- their amount total
    rejected_count      INT              NOT NULL CONSTRAINT df_pcso_feed_run_jc DEFAULT 0, -- records put in the rejected queue
    rejected_total      DECIMAL(19, 4)   NOT NULL CONSTRAINT df_pcso_feed_run_jt DEFAULT 0, -- their amount total
    duplicate_count     INT              NOT NULL CONSTRAINT df_pcso_feed_run_dc DEFAULT 0, -- records received before (skipped by their key)
    reconciliation      NVARCHAR(8)      NULL CONSTRAINT ck_pcso_feed_run_recon CHECK (reconciliation IS NULL OR reconciliation IN ('AGREES', 'DIFFERS')), -- declared against received, and received against posted + rejected + duplicates
    reconciliation_note NVARCHAR(1000)   NULL, -- what differed
    error_message       NVARCHAR(2000)   NULL, -- why the run failed
    triggered_by        BIGINT           NULL CONSTRAINT fk_pcso_feed_run_by REFERENCES iam.fas_user (id), -- who ran it on demand
    run_as_user_id      BIGINT           NULL CONSTRAINT fk_pcso_feed_run_as2 REFERENCES iam.fas_user (id) -- the account the records were posted as
);
CREATE INDEX ix_pcso_feed_run_feed ON intg.pcso_feed_run (feed_code, started_at);
GO

-- One record received from a feed, kept once by the sender's key: what it said, and what became of it.
CREATE TABLE intg.pcso_feed_record (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_pcso_feed_record PRIMARY KEY, -- internal key
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_pcso_feed_record_public UNIQUE, -- key used by the API
    feed_code     NVARCHAR(20)     NOT NULL CONSTRAINT fk_pcso_feed_record_feed REFERENCES intg.pcso_feed (code), -- the feed
    record_type   NVARCHAR(20)     NOT NULL, -- e.g. GUARANTEE_LETTER, PAYROLL, REMITTANCE, EMPLOYEE, SALES, PRIZE
    source_key    NVARCHAR(100)    NOT NULL, -- the sender's record ID (idempotency key)
    run_id        BIGINT           NOT NULL CONSTRAINT fk_pcso_feed_record_run REFERENCES intg.pcso_feed_run (id), -- the run that last handled it
    business_date DATE             NOT NULL, -- the business date of the message
    payload       NVARCHAR(MAX)    NOT NULL, -- the record as received (JSON object)
    amount        DECIMAL(19, 4)   NULL, -- the record's amount, for the control totals
    summary       NVARCHAR(300)    NULL, -- what the record is about, e.g. the payee or outlet
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_pcso_feed_record_status CHECK (status IN ('POSTED', 'RECORDED', 'REJECTED', 'RESOLVED')), -- POSTED: handed to a module; RECORDED: kept for reference; RESOLVED: closed from the queue without posting
    errors        NVARCHAR(2000)   NULL, -- why it was rejected
    target_kind   NVARCHAR(30)     NULL, -- what it became: an upload or a disbursement voucher
    target_id     NVARCHAR(40)     NULL, -- that document's ID
    target_ref    NVARCHAR(100)    NULL, -- that document's reference, as shown
    attempts      INT              NOT NULL CONSTRAINT df_pcso_feed_record_att DEFAULT 1, -- times received or retried
    received_at   DATETIME2(3)     NOT NULL, -- UTC, first received
    updated_at    DATETIME2(3)     NOT NULL, -- UTC, last change
    resolved_by   BIGINT           NULL CONSTRAINT fk_pcso_feed_record_resolver REFERENCES iam.fas_user (id), -- who closed it from the queue
    resolution    NVARCHAR(1000)   NULL, -- why it was closed without posting
    CONSTRAINT uq_pcso_feed_record_key UNIQUE (feed_code, record_type, source_key)
);
CREATE INDEX ix_pcso_feed_record_status ON intg.pcso_feed_record (feed_code, status, business_date);
GO

INSERT INTO intg.pcso_feed (code, name, system_name, source_kind, endpoint_url, message_format, enabled, pull_time, lookback_days, updated_at) VALUES
    ('CSIS', N'Approved charity assistance (guarantee letters)', N'Charity Services Information System (CSIS)', 'SIMULATOR', NULL, 'JSON', 0, '06:00', 3, SYSUTCDATETIME()),
    ('HRIS', N'Payroll, remittances and employee master', N'Human resources information system (HRIS)', 'SIMULATOR', NULL, 'CSV', 0, '06:15', 3, SYSUTCDATETIME()),
    ('LOTTERY', N'Daily lottery sales, commissions and prizes', N'Lottery sales system (betting platform)', 'SIMULATOR', NULL, 'JSON', 0, '06:30', 3, SYSUTCDATETIME());
GO

-- 3. SMS budget ---------------------------------------------------------------------------------------------------
ALTER TABLE ntf.sms_quota_alert ADD cost DECIMAL(19, 2) NULL; -- SMS cost of the month when a budget alert was raised
ALTER TABLE ntf.sms_quota_alert ADD budget DECIMAL(19, 2) NULL; -- the monthly SMS budget in force then
GO
ALTER TABLE ntf.sms_quota_alert DROP CONSTRAINT ck_ntfq_level;
ALTER TABLE ntf.sms_quota_alert ADD CONSTRAINT ck_ntfq_level CHECK (alert_level IN ('THRESHOLD', 'QUOTA', 'BUDGET_PCT', 'BUDGET'));
GO

-- Settings, approved like every setting (maker-checker, effective-dated).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('notifications.sms.monthly-budget',
     N'SMS budget per month in pesos (CL-041); administrators are alerted at the alert percent of it and when it is used up',
     'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('intg.feeds.accounts',
     N'Accounts the PCSO system feeds post to: JSON {"csisFund","csisCharge","payrollFund","salaries","pera","dueBir","dueGsis","duePagibig","duePhilhealth","netPay","cashInBank"} (account codes); built-in demo accounts when not set',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('intg.feeds.csis-max-per-letter',
     N'Largest amount one CSIS guarantee letter may carry; larger letters are rejected for review (pesos)',
     'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- Permissions -----------------------------------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('intg:feed:read', 'integration', N'View the PCSO system feeds, their runs, records and rejected queue'),
    ('intg:feed:run', 'integration', N'Pull a PCSO system feed now and retry rejected records'),
    ('intg:feed:manage', 'integration', N'Change a feed''s settings and close rejected records without posting');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('INTEGRATION_ADMIN', 'intg:feed:read'), ('INTEGRATION_ADMIN', 'intg:feed:run'), ('INTEGRATION_ADMIN', 'intg:feed:manage'),
    ('SYSTEM_ADMIN', 'intg:feed:read'), ('AUDITOR', 'intg:feed:read'),
    ('ACCOUNTANT', 'intg:feed:read'), ('ACCOUNTANT', 'intg:feed:run'), ('CHIEF_ACCOUNTANT', 'intg:feed:read'),
    ('REVENUE_ACCOUNTANT', 'intg:feed:read'), ('REVENUE_ACCOUNTANT', 'intg:feed:run'), ('AR_SUPERVISOR', 'intg:feed:read'),
    ('AP_CLERK', 'intg:feed:read'), ('AP_CLERK', 'intg:feed:run')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);
GO
