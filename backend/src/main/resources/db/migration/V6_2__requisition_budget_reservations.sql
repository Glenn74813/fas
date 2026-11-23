-- Requisitions and stock (MP 11-08, 11-10):
--  * item-level budget control on requisitions (RIS) of the funds listed in the approved setting inv.ris-budget-control: on
--    submission the estimated cost of the items (at their average cost) is pre-committed against the requesting office's
--    budget for each item category's expense account; on issue it becomes actual at the issue cost; on rejection or
--    cancellation it is released;
--  * stock reservations: an approved, not yet issued RIS holds its quantities in the order of approval, so a later
--    requisition is not issued stock held for an earlier one (computed, no table);
--  * purchase requests drafted from the reorder list, so the supply officer may prepare purchase requests.
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('inv.ris-budget-control', N'Funds whose requisitions (RIS) are checked and charged against the requesting office''s budget item by item: JSON array of fund codes, e.g. ["OPERATING"]; empty for none',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);

CREATE TABLE inv.ris_budget (
    ris_id          BIGINT           NOT NULL CONSTRAINT fk_risb_ris REFERENCES inv.ris (id),
    account_code    NVARCHAR(50)     NOT NULL,
    estimate        DECIMAL(19,4)    NOT NULL CONSTRAINT ck_risb_estimate CHECK (estimate >= 0),
    budget_line_id  UNIQUEIDENTIFIER NULL,
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_risb_status CHECK (status IN ('COMMITTED', 'ACTUAL', 'RELEASED')),
    acknowledgement NVARCHAR(1000)   NULL,
    CONSTRAINT pk_ris_budget PRIMARY KEY (ris_id, account_code)
);

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'proc:pr:create' FROM iam.role r
WHERE r.code = 'SUPPLY_OFFICER'
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'proc:pr:create');
