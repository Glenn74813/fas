-- Increment 83: notifications for approvals (TOR 8.1) and the SMS gateway's recurring cost (TOR 8.2; CL-041).
-- 1. Each user chooses, per kind of notice, whether it also goes by e-mail and by SMS; some e-mail notices are mandatory
--    (an approval waiting, an overdue approval) and the in-system notice always goes. Quiet hours hold SMS until they
--    end. SMS goes only to a mobile number the user verified with a code (consent, RA 10173), when the setting allows it.
-- 2. A daily summary by e-mail of the approvals waiting for each person (once a day per person).
-- 3. Delivery facts per message: the department it is charged to, the provider and its message ID, SMS segments and
--    the cost per segment in force when sent, and the delivery report (DLR) from the gateway. Administrators can cancel
--    a message waiting to be sent or send a failed one again.
-- 4. SMS usage and cost: the approved cost per message segment, the monthly quota and the alert threshold, the
--    contracted provider's name; each threshold alert is raised once a month.

-- 1. Delivery facts ------------------------------------------------------------------------------------------------
ALTER TABLE ntf.notification ADD
    org_unit_id         BIGINT         NULL CONSTRAINT fk_ntf_org_unit REFERENCES org.org_unit (id),  -- office charged
    provider            NVARCHAR(40)   NULL,      -- the channel adapter that sent it: SMTP, HTTP gateway, simulator
    provider_message_id NVARCHAR(100)  NULL,      -- the gateway's ID, matched by its delivery reports
    segments            INT            NULL CONSTRAINT ck_ntf_segments CHECK (segments IS NULL OR segments BETWEEN 1 AND 10),
    unit_cost           DECIMAL(19, 4) NULL CONSTRAINT ck_ntf_unit_cost CHECK (unit_cost IS NULL OR unit_cost >= 0),
    delivery_status     NVARCHAR(12)   NULL
        CONSTRAINT ck_ntf_delivery CHECK (delivery_status IS NULL OR delivery_status IN ('DELIVERED', 'UNDELIVERED', 'EXPIRED', 'REJECTED', 'UNKNOWN')),
    delivery_detail     NVARCHAR(200)  NULL,
    delivered_at        DATETIME2(3)   NULL,
    cancelled_by        BIGINT         NULL CONSTRAINT fk_ntf_cancelled_by REFERENCES iam.fas_user (id),
    cancel_reason       NVARCHAR(500)  NULL;
GO

ALTER TABLE ntf.notification DROP CONSTRAINT ck_ntf_status;
ALTER TABLE ntf.notification ADD CONSTRAINT ck_ntf_status
    CHECK (status IN ('UNREAD', 'READ', 'PENDING', 'SENDING', 'SENT', 'FAILED', 'CANCELLED'));
CREATE INDEX ix_ntf_provider_message ON ntf.notification (provider_message_id) WHERE provider_message_id IS NOT NULL;
CREATE INDEX ix_ntf_usage ON ntf.notification (channel, sent_at) INCLUDE (status, org_unit_id, segments, unit_cost, provider, delivery_status);
CREATE INDEX ix_ntf_log ON ntf.notification (created_at) INCLUDE (channel, status, category);
GO

-- 2. Preferences, quiet hours, verified mobile number --------------------------------------------------------------
CREATE TABLE ntf.preference (
    user_id    BIGINT       NOT NULL CONSTRAINT fk_ntfp_user REFERENCES iam.fas_user (id),
    category   NVARCHAR(40) NOT NULL,
    channel    NVARCHAR(10) NOT NULL CONSTRAINT ck_ntfp_channel CHECK (channel IN ('EMAIL', 'SMS')),
    enabled    BIT          NOT NULL,
    updated_at DATETIME2(3) NOT NULL,
    CONSTRAINT pk_ntf_preference PRIMARY KEY (user_id, category, channel)
);

CREATE TABLE ntf.user_setting (
    user_id         BIGINT        NOT NULL CONSTRAINT pk_ntf_user_setting PRIMARY KEY CONSTRAINT fk_ntfs_user REFERENCES iam.fas_user (id),
    quiet_start     TIME(0)       NULL,     -- Philippine time; SMS falling in quiet hours wait until they end
    quiet_end       TIME(0)       NULL,
    digest          BIT           NOT NULL CONSTRAINT df_ntfs_digest DEFAULT 1,
    verified_mobile NVARCHAR(20)  NULL,     -- the number the user proved they hold; SMS stops if the number changes
    verified_at     DATETIME2(3)  NULL,
    code_hash       NVARCHAR(100) NULL,     -- SHA-256 of the one-time code, never the code
    code_mobile     NVARCHAR(20)  NULL,
    code_sent_at    DATETIME2(3)  NULL,
    code_expires_at DATETIME2(3)  NULL,
    code_attempts   INT           NOT NULL CONSTRAINT df_ntfs_attempts DEFAULT 0,
    updated_at      DATETIME2(3)  NOT NULL,
    row_version     BIGINT        NOT NULL CONSTRAINT df_ntfs_rv DEFAULT 0,
    CONSTRAINT ck_ntfs_quiet CHECK ((quiet_start IS NULL AND quiet_end IS NULL) OR (quiet_start IS NOT NULL AND quiet_end IS NOT NULL AND quiet_start <> quiet_end))
);

-- 3. Daily summary of waiting approvals: one per person per day (the key is the claim across nodes) -------------------
CREATE TABLE ntf.digest_run (
    user_id    BIGINT       NOT NULL CONSTRAINT fk_ntfd_user REFERENCES iam.fas_user (id),
    run_date   DATE         NOT NULL,
    task_count INT          NOT NULL,
    sent_at    DATETIME2(3) NOT NULL,
    CONSTRAINT pk_ntf_digest_run PRIMARY KEY (user_id, run_date)
);

-- 4. SMS quota alerts: once a month per level -----------------------------------------------------------------------
CREATE TABLE ntf.sms_quota_alert (
    month_start DATE         NOT NULL,
    alert_level NVARCHAR(10) NOT NULL CONSTRAINT ck_ntfq_level CHECK (alert_level IN ('THRESHOLD', 'QUOTA')),
    sms_count   INT          NOT NULL,
    quota       INT          NOT NULL,
    raised_at   DATETIME2(3) NOT NULL,
    CONSTRAINT pk_ntf_sms_quota_alert PRIMARY KEY (month_start, alert_level)
);
GO

-- Settings, approved like every setting (maker-checker, effective-dated). Definitions only: no value until PCSO
-- approves one. The cost is the contracted price per SMS segment (CL-041); FAS does not assume one.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('notifications.templates',
     N'Notification message templates: JSON list of {category, subject, body, sms} with {subject}, {body}, {name}, {link}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.cost-per-segment',
     N'Contracted price of one SMS segment in pesos (CL-041), for the monthly SMS usage and cost report',
     'DECIMAL', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.monthly-quota',
     N'SMS segments budgeted per month; administrators are alerted at the threshold and when it is reached',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.alert-percent',
     N'Share of the monthly SMS quota (1-100) at which administrators are alerted; 80 when not set',
     'INTEGER', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.stop-at-quota',
     N'true: SMS beyond the monthly quota are not sent (in-system and e-mail notices still go)',
     'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.require-verified',
     N'false: SMS may go to a mobile number the user has not verified; true when not set',
     'BOOLEAN', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('notifications.sms.provider-name',
     N'Name of the contracted SMS gateway provider, shown in the SMS usage and cost report',
     'STRING', 'GLOBAL', SYSUTCDATETIME(), NULL);

UPDATE cfg.config_key SET description =
    N'Comma-separated notification kinds also sent by SMS (TASK_PENDING, TASK_REMINDER, TASK_ESCALATED, TASK_REASSIGNED, WORKFLOW_OUTCOME)'
WHERE config_key = 'notifications.sms.categories';

-- Permissions -------------------------------------------------------------------------------------------------------
INSERT INTO iam.permission (code, module, description) VALUES
    ('ntf:delivery:read', 'notifications', N'View the e-mail and SMS delivery log and the SMS usage and cost report'),
    ('ntf:delivery:manage', 'notifications', N'Cancel e-mail and SMS waiting to be sent, or send failed ones again');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('INTEGRATION_ADMIN', 'ntf:delivery:read'), ('INTEGRATION_ADMIN', 'ntf:delivery:manage'),
    ('WORKFLOW_ADMIN', 'ntf:delivery:read'), ('AUDITOR', 'ntf:delivery:read'), ('BUDGET_OFFICER', 'ntf:delivery:read')
) AS m (role_code, p) ON r.code = m.role_code
WHERE NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = m.p);
GO
