-- Increment 62: disclosures PFRS asks for that no other module keeps (TOR 1.1, 2.1.1): provisions and contingent
-- liabilities and assets (PAS 37), related-party relationships and transactions (PAS 24), and events after the
-- reporting period (PAS 10). The accountant records them for a fiscal year; another person approves them; approved
-- ones print as schedules in the notes to the financial statements.

CREATE TABLE rpt.disclosure (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_disclosure PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_disclosure_public UNIQUE,
    year_no         INT              NOT NULL,
    kind            NVARCHAR(30)     NOT NULL CONSTRAINT ck_disclosure_kind CHECK (kind IN
                        ('PROVISION', 'CONTINGENT_LIABILITY', 'CONTINGENT_ASSET', 'RELATED_PARTY', 'SUBSEQUENT_EVENT')),
    title           NVARCHAR(200)    NOT NULL,
    details         NVARCHAR(4000)   NOT NULL,
    party           NVARCHAR(200)    NULL,           -- related party
    relationship    NVARCHAR(200)    NULL,           -- related party: e.g. key management personnel, the national government
    amount          DECIMAL(19, 2)   NULL,           -- provision carried / estimate / transactions in the year / effect of the event
    balance         DECIMAL(19, 2)   NULL,           -- related party: outstanding at year end
    event_date      DATE             NULL,           -- event after the reporting period
    adjusting       BIT              NULL,           -- event after the reporting period: adjusting (booked) or not (disclosed only)
    journal_no      NVARCHAR(40)     NULL,           -- the journal that recognised a provision or an adjusting event
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_disclosure_status CHECK (status IN ('DRAFT', 'APPROVED')),
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_disclosure_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    approved_by     BIGINT           NULL CONSTRAINT fk_disclosure_approver REFERENCES iam.fas_user (id),
    approved_at     DATETIME2(3)     NULL,
    CONSTRAINT ck_disclosure_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
CREATE INDEX ix_disclosure_year ON rpt.disclosure (year_no, kind);
