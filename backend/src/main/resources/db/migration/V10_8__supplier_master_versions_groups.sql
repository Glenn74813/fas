-- Increment 88: claimant/vendor/supplier master data (TOR 12.1-12.10).
--
-- 12.4/12.2/12.3: account groups are an approved, effective-dated setting (sup.account-groups) instead of a fixed
-- REGULAR/ONE_TIME list: each group names its kind (supplier or claimant), its required fields, the numbering series
-- of its codes, its default reconciliation account, a limit on vouchers (one-time payees) and whether its records are
-- confidential. Built-in defaults (regular, one-time, claimant) apply until PCSO approves its own list.
ALTER TABLE sup.supplier DROP CONSTRAINT ck_supplier_group;
ALTER TABLE sup.supplier ALTER COLUMN account_group NVARCHAR(20) NOT NULL;
GO

-- 12.7/12.8: a change states the date it takes effect (never before the day it is requested, unless it is an
-- authorized correction), keeps the values it replaces (field-level change log) and, for a code from a numbering
-- series, the number it took (voided if the request is rejected).
ALTER TABLE sup.supplier_change ADD
    effective_from       DATE             NULL,
    correction           BIT              NOT NULL CONSTRAINT df_sc_correction DEFAULT 0,
    before_json          NVARCHAR(MAX)    NULL,
    number_allocation_id UNIQUEIDENTIFIER NULL;
GO

-- 12.8: every approved version of a supplier's details with the date it took effect. Documents and reports as of a
-- date use the version in force on that date; the supplier row holds the version in force today. Versions are never
-- rewritten or deleted; a future-dated version is applied to the supplier row on its date.
CREATE TABLE sup.supplier_version (
    id                     BIGINT IDENTITY NOT NULL CONSTRAINT pk_supplier_version PRIMARY KEY,
    supplier_id            BIGINT          NOT NULL CONSTRAINT fk_sv_supplier REFERENCES sup.supplier (id),
    version_no             INT             NOT NULL,
    effective_from         DATE            NOT NULL,
    name                   NVARCHAR(300)   NOT NULL,
    trade_name             NVARCHAR(300)   NULL,
    supplier_type          NVARCHAR(20)    NOT NULL,
    tin                    NVARCHAR(20)    NULL,
    vat_status             NVARCHAR(10)    NOT NULL,
    address                NVARCHAR(500)   NULL,
    contact_person         NVARCHAR(200)   NULL,
    email                  NVARCHAR(254)   NULL,
    phone                  NVARCHAR(40)    NULL,
    fax                    NVARCHAR(40)    NULL,
    philgeps_no            NVARCHAR(40)    NULL,
    payment_terms_days     INT             NULL,
    account_group          NVARCHAR(20)    NOT NULL,
    tax_category           NVARCHAR(30)    NULL,
    reconciliation_account NVARCHAR(50)    NULL,
    correction             BIT             NOT NULL,
    change_id              BIGINT          NULL CONSTRAINT fk_sv_change REFERENCES sup.supplier_change (id),
    approved_by            BIGINT          NULL,
    recorded_at            DATETIME2(3)    NOT NULL,
    applied                BIT             NOT NULL,
    CONSTRAINT uq_sv_version UNIQUE (supplier_id, version_no)
);
CREATE INDEX ix_sv_effective ON sup.supplier_version (supplier_id, effective_from);
CREATE INDEX ix_sv_due ON sup.supplier_version (applied, effective_from);
GO

INSERT INTO sup.supplier_version (supplier_id, version_no, effective_from, name, trade_name, supplier_type, tin, vat_status, address,
                                  contact_person, email, phone, fax, philgeps_no, payment_terms_days, account_group, tax_category,
                                  reconciliation_account, correction, change_id, approved_by, recorded_at, applied)
SELECT s.id, 1, CAST(s.created_at AS DATE), s.name, s.trade_name, s.supplier_type, s.tin, s.vat_status, s.address, s.contact_person,
       s.email, s.phone, s.fax, s.philgeps_no, s.payment_terms_days, s.account_group, s.tax_category, s.reconciliation_account, 0, NULL,
       NULL, SYSUTCDATETIME(), 1
FROM sup.supplier s;
GO

CREATE TRIGGER sup.trg_supplier_version_kept ON sup.supplier_version AFTER UPDATE, DELETE AS
BEGIN
    SET NOCOUNT ON;
    IF NOT EXISTS (SELECT 1 FROM deleted) RETURN;
    IF NOT EXISTS (SELECT 1 FROM inserted)
        THROW 52880, 'Supplier versions are kept and cannot be deleted (TOR 12.8)', 1;
    IF UPDATE(supplier_id) OR UPDATE(version_no) OR UPDATE(effective_from) OR UPDATE(name) OR UPDATE(trade_name) OR UPDATE(supplier_type)
       OR UPDATE(tin) OR UPDATE(vat_status) OR UPDATE(address) OR UPDATE(account_group) OR UPDATE(tax_category)
       OR UPDATE(reconciliation_account) OR UPDATE(payment_terms_days) OR UPDATE(correction) OR UPDATE(change_id)
        THROW 52881, 'Supplier versions are not rewritten; a change is a new version (TOR 12.8)', 1;
END;
GO

-- 12.1/12.5: a status change takes effect on its date (a future one is applied on that date) and names its request.
ALTER TABLE sup.supplier_status_history ADD
    effective_from DATE   NULL,
    applied        BIT    NOT NULL CONSTRAINT df_ssh_applied DEFAULT 1,
    change_id      BIGINT NULL;
GO
UPDATE sup.supplier_status_history SET effective_from = CAST(changed_at AS DATE) WHERE effective_from IS NULL;
CREATE INDEX ix_ssh_due ON sup.supplier_status_history (applied, effective_from);
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('sup.account-groups', N'Supplier and claimant account groups (TOR 12.2-12.4, 12.9): JSON list of {code, name, kind (SUPPLIER or CLAIMANT), oneTime, series (numbering series of its codes), reconciliationAccount, requiredFields[], maxVouchers, confidential, manualCode, active}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- Claimants (prize winners, charity beneficiaries and other non-supplier payees) are confidential: only the roles that
-- pay or audit them see their records.
INSERT INTO iam.permission (code, module, description) VALUES
    ('sup:claimant:read', 'suppliers', N'View claimants (prize winners, beneficiaries and other confidential payees)');

INSERT INTO iam.role_permission (role_id, permission_code)
SELECT r.id, 'sup:claimant:read' FROM iam.role r
WHERE r.code IN ('SUPPLIER_ADMIN', 'SUPPLIER_APPROVER', 'AP_CLERK', 'ACCOUNTANT', 'CHIEF_ACCOUNTANT', 'AUDITOR', 'TREASURER')
  AND NOT EXISTS (SELECT 1 FROM iam.role_permission x WHERE x.role_id = r.id AND x.permission_code = 'sup:claimant:read');
GO
