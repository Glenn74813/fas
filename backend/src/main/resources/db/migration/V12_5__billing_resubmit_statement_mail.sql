-- Increment 94, open items (2026-12-11): a penalty or fee adjustment that was rejected or withdrawn is resubmitted
-- (the draft is cancelled and a new penalty bill raised, linked to it; CL-114), and statements of account are
-- e-mailed to customers (TOR 16.2, 16.3; CL-079), each e-mail kept with its outcome.

-- 1. Withdrawn adjustments and resubmissions ----------------------------------------------------------------------
ALTER TABLE bill.charge_adjustment DROP CONSTRAINT ck_chadj_status;
ALTER TABLE bill.charge_adjustment DROP CONSTRAINT ck_chadj_decided;
GO
ALTER TABLE bill.charge_adjustment ADD CONSTRAINT ck_chadj_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN'));
ALTER TABLE bill.charge_adjustment ADD CONSTRAINT ck_chadj_decided
    CHECK (status IN ('PENDING', 'WITHDRAWN') OR (decided_by IS NOT NULL AND decided_at IS NOT NULL));
ALTER TABLE bill.charge_adjustment ADD resubmitted_bill_id BIGINT NULL -- the penalty bill raised in place of this one's draft
    CONSTRAINT fk_chadj_resubmitted REFERENCES bill.billing_statement (id);
GO

-- 2. Statements of account by e-mail --------------------------------------------------------------------------------
CREATE TABLE bill.statement_mail (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_statement_mail PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_statement_mail_public UNIQUE,
    customer_id     BIGINT           NOT NULL CONSTRAINT fk_stmail_customer REFERENCES bill.customer (id),
    period_from     DATE             NOT NULL,
    as_of           DATE             NOT NULL,
    consolidated    BIT              NOT NULL,
    email           NVARCHAR(254)    NOT NULL,
    closing_balance DECIMAL(19, 2)   NOT NULL, -- the balance the e-mail stated
    overdue         DECIMAL(19, 2)   NOT NULL,
    status          NVARCHAR(8)      NOT NULL CONSTRAINT ck_stmail_status CHECK (status IN ('SENT', 'FAILED')),
    simulated       BIT              NOT NULL, -- the mail simulator of tests and the local portal, not a real mail service
    error           NVARCHAR(1000)   NULL,
    sent_by         BIGINT           NOT NULL CONSTRAINT fk_stmail_user REFERENCES iam.fas_user (id),
    sent_at         DATETIME2(3)     NOT NULL
);
CREATE INDEX ix_stmail_customer ON bill.statement_mail (customer_id, sent_at DESC);
