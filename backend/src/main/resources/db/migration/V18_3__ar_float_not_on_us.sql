-- Increment 183 (2026-12-16): float and Not-on-Us transactions of agents' remittances (TOR 25.1.10; register MP-8.3-02,
-- CL-028). PCSO has not defined the terms, so the definitions are the approved setting ar.float-policy, with a demo
-- placeholder in force until one is approved (Philippine practice: PCHC Check Image Clearing System, one banking day
-- since 20 January 2017; returns by the next banking day, BSP Circular No. 705 s. 2010; InstaPay real time and PESONet
-- batch, BSP Circular No. 980 s. 2017):
--   float      = a remittance credited by the depository bank but not yet cleared (available), with its days in float;
--   Not-on-Us  = a remittance paid through a bank other than the depository bank of the PCSO account it was paid into
--                (a check drawn on another bank, an InstaPay or PESONet transfer from another bank).
-- The banks' remittance reports carry only the mode of payment; what a check was drawn on and how it cleared is recorded
-- per remittance in ar.remittance_clearing (from the bank's clearing and returned-check advices).

-- 1. The setting -----------------------------------------------------------------------------------------------------
INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('ar.float-policy', N'Float and Not-on-Us definitions of agents'' remittances (TOR 25.1.10): JSON {basis, checkClearingDays, onUsCheckClearingDays, ageing[], channels[{paymentMode, name, instrument (CASH, CHECK, EPAY, OTHER), onUs (DEPOSITORY, OTHER_BANK, DRAWEE), clearingDays, confirm}]}; paymentMode * is the channel of any other mode',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO

-- 2. Clearing details of a remittance ----------------------------------------------------------------------------------
-- The bank's clearing facts of one remittance: the instrument when it differs from its channel's (a check deposited over
-- the counter), the bank a check was drawn on or a transfer came from, and whether and when it cleared or was returned.
CREATE TABLE ar.remittance_clearing (
    id              BIGINT IDENTITY  NOT NULL CONSTRAINT pk_ar_remittance_clearing PRIMARY KEY,
    remittance_id   BIGINT           NOT NULL CONSTRAINT fk_ar_rcl_remittance REFERENCES ar.remittance (id)
                                     CONSTRAINT uq_ar_rcl_remittance UNIQUE, -- the remittance (one clearing record each)
    instrument      NVARCHAR(10)     NULL CONSTRAINT ck_ar_rcl_instrument CHECK (instrument IS NULL OR instrument IN ('CASH', 'CHECK', 'EPAY', 'OTHER')), -- how it was paid, when not as its channel says
    drawee_bank     NVARCHAR(200)    NULL, -- the bank the check was drawn on or the transfer came from (empty: as the channel says)
    check_no        NVARCHAR(30)     NULL, -- the check number, for checks
    status          NVARCHAR(10)     NOT NULL CONSTRAINT ck_ar_rcl_status CHECK (status IN ('PENDING', 'CLEARED', 'RETURNED')), -- the bank's advice: not yet known, cleared or returned
    status_date     DATE             NULL, -- the date it cleared or was returned (required unless pending)
    return_reason   NVARCHAR(300)    NULL, -- why a returned check was dishonoured (e.g. drawn against insufficient funds)
    note            NVARCHAR(1000)   NULL, -- the source of the facts (the bank's advice) or other remarks
    recorded_by     BIGINT           NOT NULL CONSTRAINT fk_ar_rcl_by REFERENCES iam.fas_user (id), -- who recorded or last changed it
    recorded_at     DATETIME2(3)     NOT NULL, -- when (UTC)
    row_version     BIGINT           NOT NULL, -- optimistic lock
    CONSTRAINT ck_ar_rcl_date CHECK (status = 'PENDING' OR status_date IS NOT NULL)
);
GO
