-- Online payment of bills through payment gateways (MP 14; TOR 26.1.3). The customer pays on the provider's own page:
-- no card number or CVV ever reaches the FAS. A payment is recorded only after the gateway's own status says it is
-- paid (callback signature checked, then a server-to-server status query), once per gateway reference.
CREATE TABLE bill.payment_intent (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_payment_intent PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_payment_intent_public UNIQUE,
    bill_id         BIGINT           NOT NULL CONSTRAINT fk_intent_bill REFERENCES bill.billing_statement (id),
    gateway         NVARCHAR(30)     NOT NULL,
    amount          DECIMAL(19,4)    NOT NULL CONSTRAINT ck_intent_amount CHECK (amount > 0),
    status          NVARCHAR(12)     NOT NULL CONSTRAINT ck_intent_status CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'EXPIRED', 'REFUNDED', 'MISMATCH')),
    provider_ref    NVARCHAR(100)    NULL,
    checkout_url    NVARCHAR(1000)   NULL,
    expires_at      DATETIME2(3)     NULL,
    created_by      BIGINT           NOT NULL,
    created_at      DATETIME2(3)     NOT NULL,
    last_checked_at DATETIME2(3)     NULL,
    paid_at         DATETIME2(3)     NULL,
    paid_amount     DECIMAL(19,4)    NULL,
    payment_id      UNIQUEIDENTIFIER NULL,
    failure_reason  NVARCHAR(500)    NULL,
    refunded_at     DATETIME2(3)     NULL,
    refund_reason   NVARCHAR(500)    NULL,
    row_version     BIGINT           NOT NULL
);
CREATE UNIQUE INDEX uq_intent_provider_ref ON bill.payment_intent (gateway, provider_ref) WHERE provider_ref IS NOT NULL;
CREATE INDEX ix_intent_status ON bill.payment_intent (status, created_at);
