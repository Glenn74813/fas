-- Capitalized improvements and reclassification of PPE (MP 10.3-04). An improvement (a betterment that extends the
-- asset's capacity or life, not routine repair) adds to its cost, and optionally its life, from the account it was first
-- charged to (posting rule FA/IMPROVEMENT_SOURCE); depreciation then spreads the carrying amount over the remaining life.
-- A reclassification moves an asset, with its cost, depreciation and impairment, to another PPE class. Both are
-- prepared by the property officer and approved by the chief accountant.
ALTER TABLE fa.asset ADD improvement_cost DECIMAL(19,4) NOT NULL CONSTRAINT df_asset_improvement DEFAULT 0;
GO

ALTER TABLE fa.asset_event DROP CONSTRAINT ck_aevent_type;
ALTER TABLE fa.asset_event ADD CONSTRAINT ck_aevent_type CHECK (event_type IN
    ('ACQUIRED', 'ISSUED', 'RETURNED', 'TRANSFERRED', 'STATUS', 'DEPRECIATED', 'DISPOSED', 'VOIDED', 'UPDATED',
     'IMPAIRED', 'TAGGED', 'COUNTED', 'REPAIR', 'IMPROVED', 'RECLASSIFIED'));
GO

CREATE TABLE fa.asset_adjustment (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_asset_adjustment PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_asset_adjustment_public UNIQUE,
    asset_id             BIGINT           NOT NULL CONSTRAINT fk_adj_asset REFERENCES fa.asset (id),
    kind                 NVARCHAR(16)     NOT NULL CONSTRAINT ck_adj_kind CHECK (kind IN ('IMPROVEMENT', 'RECLASSIFICATION')),
    adjustment_date      DATE             NOT NULL,
    amount               DECIMAL(19,4)    NULL CONSTRAINT ck_adj_amount CHECK (amount IS NULL OR amount > 0),
    added_life_months    INT              NULL CONSTRAINT ck_adj_life CHECK (added_life_months IS NULL OR added_life_months BETWEEN 0 AND 600),
    from_class_id        BIGINT           NULL CONSTRAINT fk_adj_from REFERENCES fa.asset_class (id),
    to_class_id          BIGINT           NULL CONSTRAINT fk_adj_to REFERENCES fa.asset_class (id),
    description          NVARCHAR(1000)   NOT NULL,
    reference            NVARCHAR(100)    NULL,             -- e.g. the voucher or contract that paid the improvement
    status               NVARCHAR(10)     NOT NULL CONSTRAINT ck_adj_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    journal_id           UNIQUEIDENTIFIER NULL,
    prepared_by          BIGINT           NOT NULL,
    prepared_at          DATETIME2(3)     NOT NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(500)    NULL,
    CONSTRAINT ck_adj_shape CHECK ((kind = 'IMPROVEMENT' AND amount IS NOT NULL AND to_class_id IS NULL)
                                OR (kind = 'RECLASSIFICATION' AND amount IS NULL AND from_class_id IS NOT NULL AND to_class_id IS NOT NULL AND from_class_id <> to_class_id))
);
CREATE UNIQUE INDEX uq_adj_pending ON fa.asset_adjustment (asset_id) WHERE status = 'PENDING';

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'FA_ADJUSTMENT', N'PPE improvement or reclassification', N'A capitalized improvement or a reclassification of PPE (MP 10.3-04)', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V6_1',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type = 'FA_ADJUSTMENT';

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, N'Chief accountant approval', 'fa:impairment:approve'
FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id
WHERE d.document_type = 'FA_ADJUSTMENT' AND v.version_no = 1;
