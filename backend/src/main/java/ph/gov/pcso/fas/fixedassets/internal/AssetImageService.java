package ph.gov.pcso.fas.fixedassets.internal;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Photos of property (TOR 22.4.5, 22.4.6). Only PNG and JPEG photos are taken, scanned and checked like every upload;
 * the approved {@code fa.asset-images} setting limits photos per asset and their size, and says how long a removed
 * photo is kept. Removing a photo takes it out of the gallery; its file stays, marked with the date it is kept until.
 */
@Service
class AssetImageService {

    static final String OWNER = "FA_ASSET_IMAGE";

    private final AssetRepository assets;
    private final AttachmentApi attachments;
    private final FaSettings settings;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    AssetImageService(AssetRepository assets, AttachmentApi attachments, FaSettings settings, JdbcClient jdbc, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.assets = assets;
        this.attachments = attachments;
        this.settings = settings;
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record ImageView(UUID id, UUID fileId, String fileName, long sizeBytes, String caption, LocalDate takenOn, String uploadedBy, Instant uploadedAt,
            boolean removed, String removedBy, Instant removedAt, String removeReason, LocalDate retainUntil) {
    }

    record Gallery(List<ImageView> images, Integer maxPerAsset, Integer maxMegabytes, Integer retainYears, boolean settingsInForce) {
    }

    @Transactional(readOnly = true)
    public Gallery gallery(UUID assetId, boolean withRemoved) {
        access.requireAny(Fa.READ);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var images = jdbc.sql("""
                SELECT public_id, attachment_id, caption, taken_on, uploaded_by, uploaded_at, status, removed_by, removed_at, remove_reason, retain_until
                FROM fa.asset_image WHERE asset_id = :a AND (:all = 1 OR status = 'ACTIVE') ORDER BY uploaded_at""").param("a", a.getId())
                .param("all", withRemoved ? 1 : 0).query((rs, n) -> {
                    var file = attachments.describe(rs.getObject(2, UUID.class));
                    Long removedBy = rs.getObject(8, Long.class);
                    return new ImageView(rs.getObject(1, UUID.class), file.id(), file.fileName(), file.sizeBytes(), rs.getString(3), rs.getObject(4, LocalDate.class),
                            name(rs.getLong(5)), rs.getObject(6, java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC), "REMOVED".equals(rs.getString(7)),
                            removedBy == null ? null : name(removedBy), rs.getObject(9, java.time.LocalDateTime.class) == null ? null
                                    : rs.getObject(9, java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString(10), rs.getObject(11, LocalDate.class));
                }).list();
        try {
            var s = settings.images(clock.today());
            return new Gallery(images, s.maxPerAsset(), s.maxMegabytes(), s.retainYears(), true);
        } catch (Errors.RuleViolation e) {
            return new Gallery(images, null, null, null, false);
        }
    }

    @Transactional
    public ImageView upload(UUID assetId, String fileName, long size, InputStream content, String caption, LocalDate takenOn) throws IOException {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        var s = settings.images(clock.today());
        var name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (!(name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg"))) {
            throw new Errors.RuleViolation("NOT_A_PHOTO", "Property photos are PNG or JPEG files");
        }
        if (size > (long) s.maxMegabytes() << 20) {
            throw new Errors.RuleViolation("PHOTO_TOO_LARGE", "A photo may be at most " + s.maxMegabytes() + " MB");
        }
        var count = jdbc.sql("SELECT COUNT(*) FROM fa.asset_image WITH (UPDLOCK, HOLDLOCK) WHERE asset_id = :a AND status = 'ACTIVE'")
                .param("a", a.getId()).query(Integer.class).single();
        if (count >= s.maxPerAsset()) {
            throw new Errors.RuleViolation("TOO_MANY_PHOTOS", "This property already has " + count + " photos, the most allowed; remove one first");
        }
        if (caption != null && caption.length() > 200) {
            throw new Errors.RuleViolation("CAPTION_TOO_LONG", "A caption is at most 200 characters");
        }
        if (takenOn != null && takenOn.isAfter(clock.today())) {
            throw new Errors.RuleViolation("TAKEN_IN_FUTURE", "The photo cannot be taken in the future");
        }
        var id = UUID.randomUUID();
        var stored = attachments.store(OWNER, id.toString(), fileName, content);
        var now = clock.now();
        jdbc.sql("""
                INSERT INTO fa.asset_image (public_id, asset_id, attachment_id, caption, taken_on, status, uploaded_by, uploaded_at, setting_id, row_version)
                VALUES (:id, :a, :f, :c, :t, 'ACTIVE', :by, :at, :s, 0)""").param("id", id).param("a", a.getId()).param("f", stored.id())
                .param("c", caption == null || caption.isBlank() ? null : caption.trim()).param("t", takenOn).param("by", currentUser.requireId())
                .param("at", java.time.LocalDateTime.ofInstant(now, ZoneOffset.UTC)).param("s", s.versionId()).update();
        audit.record(AuditEntry.of(Fa.MODULE, "images", "ASSET_PHOTO_ADDED").object("Asset", a.getPublicId()).transactionRef(a.getPropertyNo())
                .after(Map.of("file", stored.fileName(), "sha256", stored.sha256(), "sizeBytes", stored.sizeBytes())).build());
        return gallery(assetId, false).images().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public ImageView remove(UUID imageId, String reason) {
        access.requireAny(Fa.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for removing the photo");
        }
        var row = jdbc.sql("""
                SELECT a.public_id, a.property_no, i.status, a.org_unit_id, a.fund_code FROM fa.asset_image i JOIN fa.asset a ON a.id = i.asset_id
                WHERE i.public_id = :id""")
                .param("id", imageId).query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5)})
                .optional().orElseThrow(() -> new Errors.NotFound("Photo"));
        access.requireRecord(Fa.MANAGE, (Long) row[3], (String) row[4], "Photo");
        if ("REMOVED".equals(row[2])) {
            throw new Errors.Conflict("ALREADY_REMOVED", "The photo is already removed");
        }
        var s = settings.images(clock.today());
        var keepUntil = clock.today().plusYears(s.retainYears());
        jdbc.sql("""
                UPDATE fa.asset_image SET status = 'REMOVED', removed_by = :by, removed_at = :at, remove_reason = :r, retain_until = :keep,
                    row_version = row_version + 1 WHERE public_id = :id""").param("by", currentUser.requireId())
                .param("at", java.time.LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("r", reason.trim()).param("keep", keepUntil)
                .param("id", imageId).update();
        audit.record(AuditEntry.of(Fa.MODULE, "images", "ASSET_PHOTO_REMOVED").object("Asset", (UUID) row[0]).transactionRef((String) row[1])
                .reason(reason).after(Map.of("retainUntil", keepUntil.toString())).build());
        return gallery((UUID) row[0], true).images().stream().filter(i -> i.id().equals(imageId)).findFirst().orElseThrow();
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }
}

/** Property photos may be viewed by anyone who may view property. */
@Component
class AssetImagePolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;
    private final JdbcClient jdbc;

    AssetImagePolicy(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return AssetImageService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        // the photo's asset must be in the user's offices (Inc 166)
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return jdbc.sql("SELECT a.org_unit_id, a.fund_code FROM fa.asset_image i JOIN fa.asset a ON a.id = i.asset_id WHERE i.public_id = :id")
                .param("id", id).query((rs, n) -> access.can(Fa.READ, AccessGuard.Scope.of(rs.getLong(1), rs.getString(2)))).optional().orElse(false);
    }
}
