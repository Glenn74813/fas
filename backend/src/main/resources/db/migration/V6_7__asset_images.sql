-- Photos of property (TOR 22.4.5, 22.4.6). The file is kept in the attachment store; this table ties it to the asset.
-- How many photos an asset may have, their size and how long removed photos are kept are the approved setting
-- fa.asset-images. A removed photo leaves the asset's gallery but its file is kept, with the date until which it must be.
CREATE TABLE fa.asset_image (
    id            BIGINT IDENTITY  NOT NULL CONSTRAINT pk_asset_image PRIMARY KEY,
    public_id     UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_asset_image_public UNIQUE,
    asset_id      BIGINT           NOT NULL CONSTRAINT fk_asset_image_asset REFERENCES fa.asset (id),
    attachment_id UNIQUEIDENTIFIER NOT NULL CONSTRAINT uq_asset_image_attachment UNIQUE,
    caption       NVARCHAR(200)    NULL,
    taken_on      DATE             NULL,
    status        NVARCHAR(10)     NOT NULL CONSTRAINT ck_asset_image_status CHECK (status IN ('ACTIVE', 'REMOVED')),
    uploaded_by   BIGINT           NOT NULL,
    uploaded_at   DATETIME2(3)     NOT NULL,
    removed_by    BIGINT           NULL,
    removed_at    DATETIME2(3)     NULL,
    remove_reason NVARCHAR(500)    NULL,
    retain_until  DATE             NULL,
    setting_id    UNIQUEIDENTIFIER NOT NULL,   -- the fa.asset-images version applied
    row_version   BIGINT           NOT NULL
);
CREATE INDEX ix_asset_image_asset ON fa.asset_image (asset_id, status);

INSERT INTO cfg.config_key (config_key, description, value_type, scope_type, created_at, created_by) VALUES
    ('fa.asset-images', N'Limits on property photos: JSON {"maxPerAsset": photos per asset (1-100), "maxMegabytes": size of one photo (1-25), "retainYears": years a removed photo is kept (0-50)}',
     'JSON', 'GLOBAL', SYSUTCDATETIME(), NULL);
