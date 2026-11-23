-- Notifications: in-system alerts, e-mail and SMS (TOR 8.1, 8.2, 22.2.3, 23.6).

CREATE SCHEMA ntf;
GO

CREATE TABLE ntf.notification (
    id                BIGINT IDENTITY  NOT NULL CONSTRAINT pk_notification PRIMARY KEY,
    public_id         UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_notification_public UNIQUE,
    recipient_user_id BIGINT           NOT NULL CONSTRAINT fk_ntf_recipient REFERENCES iam.fas_user (id),
    channel           NVARCHAR(10)     NOT NULL CONSTRAINT ck_ntf_channel CHECK (channel IN ('IN_APP', 'EMAIL', 'SMS')),
    category          NVARCHAR(40)     NOT NULL,
    subject           NVARCHAR(200)    NOT NULL,
    body              NVARCHAR(2000)   NOT NULL,
    link              NVARCHAR(400)    NULL,
    address           NVARCHAR(256)    NULL,
    status            NVARCHAR(10)     NOT NULL
        CONSTRAINT ck_ntf_status CHECK (status IN ('UNREAD', 'READ', 'PENDING', 'SENDING', 'SENT', 'FAILED')),
    attempts          INT              NOT NULL CONSTRAINT df_ntf_attempts DEFAULT 0,
    next_attempt_at   DATETIME2(3)     NULL,
    claimed_at        DATETIME2(3)     NULL,
    last_error        NVARCHAR(500)    NULL,
    created_at        DATETIME2(3)     NOT NULL,
    sent_at           DATETIME2(3)     NULL,
    read_at           DATETIME2(3)     NULL,
    row_version       BIGINT           NOT NULL,
    CONSTRAINT ck_ntf_address CHECK (channel = 'IN_APP' OR address IS NOT NULL)
);
CREATE INDEX ix_ntf_inbox ON ntf.notification (recipient_user_id, channel, status, created_at);
CREATE INDEX ix_ntf_dispatch ON ntf.notification (status, next_attempt_at) WHERE channel IN ('EMAIL', 'SMS');
GO

-- Optional mobile number for SMS. Personal data (RA 10173): masked in every API view.
ALTER TABLE iam.fas_user ADD mobile_number NVARCHAR(20) NULL;
GO
