package ph.gov.pcso.fas.fixedassets.internal;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Property tags (TOR 22.4.11; MP-10.5-01, 10.5-04). Each registered item gets a unique tag number, printed in text and as
 * a QR code (a 1D barcode of a number this long does not fit a 2-inch label, CL-081). The QR code carries the tag
 * number and the fields PCSO lists in {@code fa.tag-fields}. A damaged or lost tag is replaced by a new version; the old
 * number is superseded, and scanning it says so and points to the item. Scanners that type what they read (keyboard
 * wedge) work in any lookup field; labels are printed from the browser on the label stock PCSO buys (2 × 1 in.,
 * TOR 22.12): no printer is driven directly.
 */
@Service
class TagService {

    private final AssetTagRepository tags;
    private final AssetRepository assets;
    private final AssetClassRepository classes;
    private final AssetHistory history;
    private final FaSettings settings;
    private final EmployeeDirectory employees;
    private final OrgDirectory org;
    private final RegisterService register;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    TagService(AssetTagRepository tags, AssetRepository assets, AssetClassRepository classes, AssetHistory history, FaSettings settings,
            EmployeeDirectory employees, OrgDirectory org, RegisterService register, AccessGuard access, CurrentUser currentUser, BusinessClock clock,
            AuditTrail audit) {
        this.tags = tags;
        this.assets = assets;
        this.classes = classes;
        this.history = history;
        this.settings = settings;
        this.employees = employees;
        this.org = org;
        this.register = register;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** A printable label: the tag number, the QR code's modules (rows of 0/1), the text it encodes, and the fields printed beside it. */
    record Label(UUID assetId, String tagCode, int version, String propertyNo, String description, List<String> qr, String qrText, Map<String, String> fields) {
    }

    record TagView(String tagCode, int version, String status, String reason, Instant createdAt, Instant supersededAt) {
    }

    record ScanResult(String scanned, boolean current, String currentTag, RegisterService.AssetView asset) {
    }

    /** Issues the first tag, or replaces the active one (a reason is then required: damaged, lost, illegible …). */
    @Transactional
    public Label issue(UUID assetId, String reason) {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        if (a.getPropertyNo() == null || a.getStatus() == Asset.Status.PENDING || a.getStatus() == Asset.Status.REJECTED
                || a.getStatus() == Asset.Status.DISPOSED) {
            throw new Errors.Conflict("ASSET_STATUS", "Only registered property that is not disposed is tagged");
        }
        var now = clock.now();
        var active = tags.findByAssetIdAndStatus(a.getId(), AssetTag.Status.ACTIVE);
        if (active.isPresent() && (reason == null || reason.isBlank())) {
            throw new Errors.RuleViolation("REASON_REQUIRED", a.getPropertyNo() + " already has tag " + active.get().getTagCode()
                    + "; state why it is replaced (e.g. damaged)");
        }
        active.ifPresent(t -> {
            t.superseded(now);
            tags.saveAndFlush(t);
        });
        var version = tags.findByAssetIdOrderByVersionNoAsc(a.getId()).size() + 1;
        var code = a.getPropertyNo() + "-T" + version;
        var tag = tags.save(new AssetTag(a.getId(), code, version, reason == null || reason.isBlank() ? null : reason.trim(), currentUser.requireId(), now));
        history.record(a, clock.today(), "TAGGED", "TAG", code, null, active.map(t -> "Replaces " + t.getTagCode() + ": " + reason.trim())
                .orElse("First tag"), currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "tags", active.isPresent() ? "TAG_REPLACED" : "TAG_ISSUED").object("Asset", a.getPropertyNo())
                .after(Map.of("tag", code)).reason(reason).build());
        return label(a, tag);
    }

    /** Labels for printing, of the items' active tags; items without one are skipped. */
    @Transactional(readOnly = true)
    public List<Label> labels(List<UUID> assetIds) {
        access.requireAny(Fa.READ);
        var out = new ArrayList<Label>();
        for (var id : assetIds) {
            var a = assets.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Asset"));
            access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
            tags.findByAssetIdAndStatus(a.getId(), AssetTag.Status.ACTIVE).ifPresent(t -> out.add(label(a, t)));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<TagView> history(UUID assetId) {
        access.requireAny(Fa.READ);
        var a = assets.findByPublicId(assetId).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
        return tags.findByAssetIdOrderByVersionNoAsc(a.getId()).stream()
                .map(t -> new TagView(t.getTagCode(), t.getVersionNo(), t.getStatus().name(), t.getReason(), t.getCreatedAt(), t.getSupersededAt())).toList();
    }

    /** What a scanned code is: a tag (current or superseded) or a property number. */
    @Transactional(readOnly = true)
    public ScanResult scan(String scanned) {
        access.requireAny(Fa.READ);
        var r = resolve(scanned);
        if (r == null) {
            throw new Errors.NotFound("Property with tag or number " + clean(scanned));
        }
        access.requireRecord(Fa.READ, r.asset().getOrgUnitId(), r.asset().getFundCode(), "Property with tag or number " + clean(scanned));
        return new ScanResult(clean(scanned), r.current(), r.currentTag(), register.view(r.asset()));
    }

    record Resolved(Asset asset, boolean current, String currentTag) {
    }

    /** Tag number (any version) or property number to the item; null when unknown. */
    Resolved resolve(String scanned) {
        var code = clean(scanned);
        if (code.isEmpty()) {
            return null;
        }
        var tag = tags.findByTagCode(code);
        if (tag.isPresent()) {
            var a = assets.findById(tag.get().getAssetId()).orElseThrow();
            var active = tags.findByAssetIdAndStatus(a.getId(), AssetTag.Status.ACTIVE).map(AssetTag::getTagCode).orElse(null);
            return new Resolved(a, tag.get().getStatus() == AssetTag.Status.ACTIVE, active);
        }
        return assets.findByPropertyNo(code).map(a -> new Resolved(a, true,
                tags.findByAssetIdAndStatus(a.getId(), AssetTag.Status.ACTIVE).map(AssetTag::getTagCode).orElse(null))).orElse(null);
    }

    /** Scanners may add a prefix symbol, spaces or an Enter; tag and property numbers are upper case. */
    static String clean(String scanned) {
        return scanned == null ? "" : scanned.trim().replace("*", "").toUpperCase(java.util.Locale.ROOT);
    }

    private Label label(Asset a, AssetTag t) {
        var fields = new LinkedHashMap<String, String>();
        var cls = classes.findById(a.getClassId()).orElseThrow();
        for (var f : settings.tagFields(clock.today())) {
            var v = switch (f) {
                case "PROPERTY_NO" -> a.getPropertyNo();
                case "DESCRIPTION" -> a.getDescription();
                case "CLASS" -> cls.getCode();
                case "SERIAL_NO" -> a.getSerialNo();
                case "MODEL" -> a.getModel();
                case "FUND" -> a.getFundCode();
                case "OFFICE" -> org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null);
                case "ACQUISITION_DATE" -> a.getAcquisitionDate().toString();
                case "ACQUISITION_COST" -> a.getAcquisitionCost().setScale(2).toPlainString();
                case "CUSTODIAN" -> a.getCustodianId() == null ? null : employees.findById(a.getCustodianId()).map(EmployeeDirectory.EmployeeRef::name).orElse(null);
                case "LOCATION" -> a.getLocation();
                default -> null;
            };
            if (v != null) {
                fields.put(f, v);
            }
        }
        var text = new StringBuilder("PCSO-FAS TAG:").append(t.getTagCode());
        fields.forEach((k, v) -> text.append('\n').append(k).append(':').append(v.replace('\n', ' ')));
        return new Label(a.getPublicId(), t.getTagCode(), t.getVersionNo(), a.getPropertyNo(), a.getDescription(), qr(text.toString()), text.toString(), fields);
    }

    /** QR code modules, error correction M, no quiet zone (the label adds its own margin). */
    static List<String> qr(String text) {
        try {
            var matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 0, EncodeHintType.CHARACTER_SET, "UTF-8"));
            var rows = new ArrayList<String>(matrix.getHeight());
            for (int y = 0; y < matrix.getHeight(); y++) {
                var row = new StringBuilder(matrix.getWidth());
                for (int x = 0; x < matrix.getWidth(); x++) {
                    row.append(matrix.get(x, y) ? '1' : '0');
                }
                rows.add(row.toString());
            }
            return rows;
        } catch (WriterException e) {
            throw new Errors.RuleViolation("TAG_TOO_LONG", "The tag's fields do not fit in a QR code; ask for fewer fields in " + Fa.TAG_FIELDS_KEY);
        }
    }
}
