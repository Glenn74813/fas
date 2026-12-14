-- Increment 168 (2026-12-14): branch-scoped access, close-out (TOR 1.6, 27.2.10 least privilege).
-- The daily posting proof of payables (ap.daily_posting) is one proof per business day for the whole entity and has
-- no office, so reviewing it is head office's: the permission was left OFFICE by V17_2 but behaves as SYSTEM.
UPDATE iam.permission SET scope_kind = 'SYSTEM' WHERE code = 'ap:ledger:review';
GO
