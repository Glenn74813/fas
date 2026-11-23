-- Budget preparation (TOR 21.1, 21.7): the year's budget proposed from planned sales and expenditures per item, cost
-- center and fund, phased by month (evenly, by percentage or by amount), and approved; the annual procurement plan
-- for the comparison with actual procurement (TOR 21.3); expense classes for the utilization registries (TOR 21.6).

CREATE TABLE bud.budget_proposal (
    id                   BIGINT IDENTITY  NOT NULL CONSTRAINT pk_budget_proposal PRIMARY KEY,
    public_id            UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_bp_public UNIQUE,
    year_no              INT              NOT NULL,
    title                NVARCHAR(200)    NOT NULL,
    basis                NVARCHAR(2000)   NULL,               -- e.g. the approved sales projection and its authority
    status               NVARCHAR(18)     NOT NULL CONSTRAINT ck_bp_status CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'CANCELLED')),
    prepared_by          BIGINT           NOT NULL CONSTRAINT fk_bp_preparer REFERENCES iam.fas_user (id),
    created_at           DATETIME2(3)     NOT NULL,
    submitted_at         DATETIME2(3)     NULL,
    workflow_instance_id UNIQUEIDENTIFIER NULL,
    decided_by           BIGINT           NULL,
    decided_at           DATETIME2(3)     NULL,
    decision_reason      NVARCHAR(1000)   NULL,
    row_version          BIGINT           NOT NULL
);

CREATE TABLE bud.proposal_line (
    id            BIGINT IDENTITY NOT NULL CONSTRAINT pk_proposal_line PRIMARY KEY,
    proposal_id   BIGINT          NOT NULL CONSTRAINT fk_pl_proposal REFERENCES bud.budget_proposal (id),
    line_no       INT             NOT NULL,
    kind          NVARCHAR(8)     NOT NULL CONSTRAINT ck_pl_kind CHECK (kind IN ('EXPENSE', 'REVENUE')),
    fund_code     NVARCHAR(30)    NOT NULL CONSTRAINT fk_pl_fund REFERENCES org.fund (code),
    org_unit_id   BIGINT          NOT NULL CONSTRAINT fk_pl_unit REFERENCES org.org_unit (id),
    account_id    BIGINT          NOT NULL CONSTRAINT fk_pl_account REFERENCES acct.account (id),
    phasing       NVARCHAR(8)     NOT NULL CONSTRAINT ck_pl_phasing CHECK (phasing IN ('EVEN', 'PERCENT', 'MONTHLY')),
    annual_amount DECIMAL(19,4)   NOT NULL CONSTRAINT ck_pl_amount CHECK (annual_amount >= 0),
    basis         NVARCHAR(500)   NULL,
    CONSTRAINT uq_pl UNIQUE (proposal_id, line_no)
);

CREATE TABLE bud.proposal_month (
    line_id   BIGINT        NOT NULL CONSTRAINT fk_pm_line REFERENCES bud.proposal_line (id),
    month_no  INT           NOT NULL CONSTRAINT ck_pm_month CHECK (month_no BETWEEN 1 AND 12),
    share_percent DECIMAL(9,4) NULL,
    amount    DECIMAL(19,4) NOT NULL CONSTRAINT ck_pm_amount CHECK (amount >= 0),
    CONSTRAINT pk_proposal_month PRIMARY KEY (line_id, month_no)
);
GO

-- The approved monthly allotment of an expense budget line; lines without one are spread evenly in the reports.
CREATE TABLE bud.budget_month (
    budget_line_id BIGINT        NOT NULL CONSTRAINT fk_bm_line REFERENCES bud.budget_line (id),
    month_no       INT           NOT NULL CONSTRAINT ck_bm_month CHECK (month_no BETWEEN 1 AND 12),
    amount         DECIMAL(19,4) NOT NULL CONSTRAINT ck_bm_amount CHECK (amount >= 0),
    CONSTRAINT pk_budget_month PRIMARY KEY (budget_line_id, month_no)
);

-- The approved revenue budget (planned sales and other income), monitored against the income posted (TOR 21.5, 21.7).
CREATE TABLE bud.revenue_budget (
    id          BIGINT IDENTITY  NOT NULL CONSTRAINT pk_revenue_budget PRIMARY KEY,
    public_id   UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_rb_public UNIQUE,
    year_no     INT              NOT NULL,
    fund_code   NVARCHAR(30)     NOT NULL CONSTRAINT fk_rb_fund REFERENCES org.fund (code),
    org_unit_id BIGINT           NOT NULL CONSTRAINT fk_rb_unit REFERENCES org.org_unit (id),
    account_id  BIGINT           NOT NULL CONSTRAINT fk_rb_account REFERENCES acct.account (id),
    amount      DECIMAL(19,4)    NOT NULL,
    proposal_id BIGINT           NOT NULL CONSTRAINT fk_rb_proposal REFERENCES bud.budget_proposal (id),
    created_at  DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_rb UNIQUE (year_no, fund_code, org_unit_id, account_id)
);

CREATE TABLE bud.revenue_month (
    revenue_budget_id BIGINT        NOT NULL CONSTRAINT fk_rm_rb REFERENCES bud.revenue_budget (id),
    month_no          INT           NOT NULL CONSTRAINT ck_rm_month CHECK (month_no BETWEEN 1 AND 12),
    amount            DECIMAL(19,4) NOT NULL,
    CONSTRAINT pk_revenue_month PRIMARY KEY (revenue_budget_id, month_no)
);
GO

-- The annual procurement plan (TOR 21.3, 24): what each office plans to buy in the year, uploaded and approved.
CREATE TABLE procurement.app_item (
    id             BIGINT IDENTITY  NOT NULL CONSTRAINT pk_app_item PRIMARY KEY,
    year_no        INT              NOT NULL,
    fund_code      NVARCHAR(30)     NOT NULL CONSTRAINT fk_app_fund REFERENCES org.fund (code),
    org_unit_id    BIGINT           NOT NULL CONSTRAINT fk_app_unit REFERENCES org.org_unit (id),
    item_code      NVARCHAR(50)     NOT NULL,                -- an inventory item code or the plan's own item reference
    description    NVARCHAR(500)    NOT NULL,
    account_code   NVARCHAR(50)     NULL,
    unit           NVARCHAR(30)     NULL,
    quantity       DECIMAL(19,4)    NULL,
    estimated_cost DECIMAL(19,4)    NOT NULL CONSTRAINT ck_app_cost CHECK (estimated_cost >= 0),
    mode           NVARCHAR(100)    NULL,                    -- mode of procurement
    schedule       NVARCHAR(50)     NULL,                    -- e.g. Q2
    import_job_id  UNIQUEIDENTIFIER NOT NULL,
    created_at     DATETIME2(3)     NOT NULL,
    CONSTRAINT uq_app_item UNIQUE (year_no, fund_code, org_unit_id, item_code)
);
GO

INSERT INTO iam.permission (code, module, description) VALUES
    ('proc:app:manage', 'procurement', N'Upload the annual procurement plan');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, m.p FROM iam.role r JOIN (VALUES
    ('BUDGET_OFFICER', 'proc:app:manage'), ('PROCUREMENT_OFFICER', 'proc:app:manage')
) AS m (role_code, p) ON r.code = m.role_code;

-- the budget officer and approver read the chart and offices to prepare the budget
INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, p.code FROM iam.role r CROSS JOIN (VALUES ('org:unit:read'), ('acct:coa:read')) AS p (code)
WHERE r.code IN ('BUDGET_OFFICER', 'BUDGET_APPROVER')
  AND EXISTS (SELECT 1 FROM iam.permission x WHERE x.code = p.code)
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = p.code);

INSERT INTO wf.workflow_definition (public_id, document_type, name, description, row_version) VALUES
    (NEWID(), 'BUDGET_PROPOSAL', N'Budget proposal', N'Approval of the year''s proposed budget (expenditures and revenue)', 0),
    (NEWID(), 'IMPORT_APP_ITEMS', N'Annual procurement plan upload', N'Approval of an uploaded annual procurement plan', 0);

INSERT INTO wf.workflow_version (public_id, definition_id, version_no, effective_from, status, proposed_at, proposal_reason,
                                 decided_at, decision_reason, row_version)
SELECT NEWID(), d.id, 1, '2026-01-01', 'APPROVED', SYSUTCDATETIME(), N'Baseline seeded by migration V5_2',
       SYSUTCDATETIME(), N'Baseline: single independent approval', 0
FROM wf.workflow_definition d WHERE d.document_type IN ('BUDGET_PROPOSAL', 'IMPORT_APP_ITEMS');

INSERT INTO wf.workflow_step (version_id, step_no, name, approver_permission)
SELECT v.id, 1, s.step_name, s.permission
FROM wf.workflow_version v
JOIN wf.workflow_definition d ON d.id = v.definition_id
JOIN (VALUES ('BUDGET_PROPOSAL', N'Budget approval', 'bud:budget:approve'),
             ('IMPORT_APP_ITEMS', N'Budget approval', 'bud:budget:approve')) AS s (document_type, step_name, permission)
  ON s.document_type = d.document_type
WHERE v.version_no = 1;

-- PCSO's classification of expense accounts into Personal Services, MOOE and Capital Outlay (not seeded, CL-087).
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('bud.expense-classes', N'Expense classes for the budget registries: JSON {"PS": [account code prefixes], "MOOE": [...], "CO": [...]}; the longest matching prefix wins',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
