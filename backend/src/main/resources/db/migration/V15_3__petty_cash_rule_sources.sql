-- Increment 112, sources: the petty cash settings' descriptions name the Philippine rules behind their placeholder values
-- (TOR 17; CL-115, CL-066). The full notes are on the placeholders. Nothing is seeded.
UPDATE cfg.config_key SET description = N'Petty cash advances and replenishment, JSON {"advancesAllowed","liquidateWithinDays","replenishAtPercent","countTolerance","certificationMax"}. Sources: advances through a PCV (GAM Vol. I ch. 6 Sec. 38); liquidate as soon as the purpose is served (Sec. 14); replenish at 75% disbursed (Sec. 35); shortages charged to the custodian (Sec. 42-43, PD 1445 Sec. 105); certification in lieu of receipt up to 300.00 (COA Circular 2017-001)'
WHERE config_key = 'cash.petty-cash-liquidation';

UPDATE cfg.config_key SET description = N'Petty cash limits, JSON {"maxPerVoucher","splitWindowDays","excludedAccounts"}: at most 15,000.00 a transaction unless allowed by law or COA (GAM Vol. I ch. 6 Sec. 35); vouchers to one payee for one account within the window count together (no splitting); accounts petty cash may not be charged to (salaries go through payroll)'
WHERE config_key = 'cash.petty-cash-rules';
