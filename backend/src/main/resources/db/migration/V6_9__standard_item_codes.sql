-- Standard coding of items across modules (TOR 22.3.2). The inventory item master becomes the one catalogue of item
-- codes: purchase requests, stock and property use its codes. An item that is not kept in stock (property, non-stock
-- supplies, services) is still catalogued, with stocked = 0, so its receipts do not enter the stock ledger.
-- standard_code holds an outside classification PCSO may adopt (e.g. a government product code); none is assumed.
ALTER TABLE inv.item ADD stocked BIT NOT NULL CONSTRAINT df_item_stocked DEFAULT 1;
ALTER TABLE inv.item ADD standard_code NVARCHAR(50) NULL;
GO
CREATE UNIQUE INDEX uq_item_standard_code ON inv.item (standard_code) WHERE standard_code IS NOT NULL;

ALTER TABLE fa.asset ADD item_code NVARCHAR(50) NULL;
GO
CREATE INDEX ix_asset_item_code ON fa.asset (item_code) WHERE item_code IS NOT NULL;
