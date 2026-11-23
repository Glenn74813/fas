-- Increment 57: notes to the financial statements (item 17 of the COA references review; PPSAS 1, GAM Vol. I ch. 19).
-- The accountant writes the notes of a fiscal year (the entity's accounting policies, explanations, breakdowns);
-- a note may carry a schedule: the closing balances of accounts this year and last, or a schedule a module provides
-- (the property, plant and equipment rolled forward). Notes are approved by another person before they are final.

CREATE TABLE rpt.statement_note (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_statement_note PRIMARY KEY,
    public_id       UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_note_public UNIQUE,
    year_no         INT              NOT NULL,
    note_no         INT              NOT NULL CONSTRAINT ck_note_no CHECK (note_no BETWEEN 1 AND 99),
    title           NVARCHAR(200)    NOT NULL,
    body            NVARCHAR(MAX)    NOT NULL,
    accounts        NVARCHAR(2000)   NULL,           -- account codes whose balances the note breaks down, comma-separated
    schedule_code   NVARCHAR(40)     NULL,           -- a module's schedule (shared.reporting.NoteSchedule), e.g. PPE_ROLL_FORWARD
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_note_status CHECK (status IN ('DRAFT', 'APPROVED')),
    prepared_by     BIGINT           NOT NULL CONSTRAINT fk_note_preparer REFERENCES iam.fas_user (id),
    prepared_at     DATETIME2(3)     NOT NULL,
    approved_by     BIGINT           NULL CONSTRAINT fk_note_approver REFERENCES iam.fas_user (id),
    approved_at     DATETIME2(3)     NULL,
    CONSTRAINT uq_note UNIQUE (year_no, note_no),
    CONSTRAINT ck_note_sod CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
