-- Increment 81 (TOR 6.2, 6.11): saved ad hoc reports run on a schedule for a user, each run kept as a spreadsheet copy
-- the user is told about through the bell (and by e-mail when the user has an address). The date-driven reports,
-- fund utilization reports and consolidation offsets of TOR 6.1-6.10 need no tables.

-- A user's schedule for a saved ad hoc report (their own or one shared with them): how often it runs and the dates it
-- covers each time. It runs as that user, so it shows only the records the user may read on the day it runs.
CREATE TABLE rpt.adhoc_schedule (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_adhoc_schedule PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_adhoc_schedule_public UNIQUE,
    report_id       BIGINT           NOT NULL CONSTRAINT fk_adhoc_schedule_report REFERENCES rpt.adhoc_report (id),
    user_id         BIGINT           NOT NULL CONSTRAINT fk_adhoc_schedule_user REFERENCES iam.fas_user (id), -- runs as, and is told
    frequency       NVARCHAR(12)     NOT NULL CONSTRAINT ck_adhoc_schedule_frequency
                                     CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY', 'QUARTERLY', 'SEMI_ANNUAL', 'YEARLY')),
    date_range      NVARCHAR(20)     NOT NULL CONSTRAINT ck_adhoc_schedule_range
                                     CHECK (date_range IN ('PREVIOUS_DAY', 'PREVIOUS_WEEK', 'PREVIOUS_MONTH', 'PREVIOUS_QUARTER', 'PREVIOUS_HALF',
                                                           'PREVIOUS_YEAR', 'MONTH_TO_DATE', 'YEAR_TO_DATE')), -- the dates each run covers
    next_run_on     DATE             NOT NULL,     -- the business date of the next run
    active          BIT              NOT NULL,
    created_at      DATETIME2(3)     NOT NULL,
    last_run_at     DATETIME2(3)     NULL,
    last_error      NVARCHAR(500)    NULL,         -- why the last run failed (e.g. the user lost access), if it did
    row_version     BIGINT           NOT NULL
);
CREATE INDEX ix_adhoc_schedule_due ON rpt.adhoc_schedule (next_run_on) WHERE active = 1;
CREATE UNIQUE INDEX uq_adhoc_schedule_user ON rpt.adhoc_schedule (report_id, user_id) WHERE active = 1;

-- One scheduled run's result as a CSV file (UTF-8), kept for its user to download.
CREATE TABLE rpt.adhoc_schedule_output (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_adhoc_schedule_output PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_adhoc_schedule_output_public UNIQUE,
    schedule_id     BIGINT           NOT NULL CONSTRAINT fk_adhoc_output_schedule REFERENCES rpt.adhoc_schedule (id),
    run_at          DATETIME2(3)     NOT NULL,
    range_from      DATE             NOT NULL,
    range_to        DATE             NOT NULL,
    file_name       NVARCHAR(200)    NOT NULL,
    content         NVARCHAR(MAX)    NOT NULL,
    row_count       INT              NOT NULL,
    truncated       BIT              NOT NULL      -- only the export limit's rows were kept
);
CREATE INDEX ix_adhoc_output_schedule ON rpt.adhoc_schedule_output (schedule_id, run_at);

-- The fund utilization reports' legal shares and the accounts holding each fund's share of the net receipts
-- (TOR 6.4(6)-(8)); without an approved value the charter's shares are used (RA 1169 Sec. 6 as amended by BP 42).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fr.fund-utilization', N'Fund utilization reports: JSON {"basis": "RA 1169 Sec. 6 as amended by BP 42 ...", "allocationAccounts": ["40202300"], "funds": [{"fund": "PRIZE", "legalShare": 0.55}, {"fund": "CHARITY", "legalShare": 0.30}, {"fund": "OPERATING", "legalShare": 0.15, "ceiling": true}]}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
