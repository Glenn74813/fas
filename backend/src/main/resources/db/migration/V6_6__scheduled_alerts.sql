-- Scheduled alerts (TOR 22.2.4): a user subscribes to a condition a module watches (warranties or insurance ending,
-- leases expiring, stock at its reorder point, stock lots expiring ...) and chooses how often to be told. A run sends
-- one notice listing what matches, and nothing when nothing does. last_run_on is claimed atomically, so a subscription
-- runs once a day at most even with several application nodes.
CREATE TABLE ntf.alert_subscription (
    id           BIGINT IDENTITY  NOT NULL CONSTRAINT pk_alert_subscription PRIMARY KEY,
    public_id    UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_alert_subscription_public UNIQUE,
    user_id      BIGINT           NOT NULL CONSTRAINT fk_alert_sub_user REFERENCES iam.fas_user (id),
    source_code  NVARCHAR(40)     NOT NULL,
    within_days  INT              NULL CONSTRAINT ck_alert_sub_days CHECK (within_days IS NULL OR within_days BETWEEN 0 AND 730),
    frequency    NVARCHAR(10)     NOT NULL CONSTRAINT ck_alert_sub_freq CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    weekday      INT              NULL CONSTRAINT ck_alert_sub_weekday CHECK (weekday IS NULL OR weekday BETWEEN 1 AND 7),
    month_day    INT              NULL CONSTRAINT ck_alert_sub_monthday CHECK (month_day IS NULL OR month_day BETWEEN 1 AND 31),
    active       BIT              NOT NULL,
    last_run_on  DATE             NULL,
    last_sent_on DATE             NULL,
    last_count   INT              NULL,
    created_at   DATETIME2(3)     NOT NULL,
    row_version  BIGINT           NOT NULL
);
CREATE INDEX ix_alert_sub_due ON ntf.alert_subscription (active, last_run_on);
CREATE INDEX ix_alert_sub_user ON ntf.alert_subscription (user_id);
