-- Increment 140 (TOR 19.1-19.13): revenue allocation gaps.
-- 19.9: the further distribution of each fund, an approved effective-dated setting.
-- 19.11: forfeited prizes booked once each to the receiving fund, by an approved treatment.

ALTER TABLE rev.prize ADD
    forfeiture_journal_id UNIQUEIDENTIFIER NULL,
    forfeiture_booked_on  DATE             NULL;
GO

CREATE INDEX ix_prize_unbooked ON rev.prize (draw_date) WHERE claimed_on IS NULL AND forfeiture_journal_id IS NULL;
GO

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('rev.fund-distribution', N'Further distribution of each fund''s allocation (TOR 19.9): JSON list of {fund, basis, parts[{code, name, rate}]}; the rates of a fund add up to 1', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL),
    ('rev.forfeiture-treatment', N'How forfeited prizes are accounted for (TOR 19.11): JSON {fromFund, toFund, basis}; booked with the PRIZE_FORFEITURE posting rules', 'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
GO
