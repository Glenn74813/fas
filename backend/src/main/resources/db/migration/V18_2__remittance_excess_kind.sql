-- Increment 182 (TOR 25.1.6): what an excess remittance left over after the agent's dues became under the approved
-- ar.remittance-allocation rule: CREDIT, the agent's credit for later sales, or REFUND, a refundable liability to an
-- agent who is no longer active. NULL when nothing was left over.
ALTER TABLE ar.remittance ADD excess_kind NVARCHAR(10) NULL CONSTRAINT ck_rem_excess_kind CHECK (excess_kind IN ('CREDIT', 'REFUND')); -- What the excess left over became: CREDIT (the agent's credit) or REFUND (refundable to an agent no longer active)
GO
UPDATE ar.remittance SET excess_kind = 'CREDIT' WHERE excess_amount > 0;
