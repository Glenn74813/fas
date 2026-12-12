package ph.gov.pcso.fas.operations.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Records retention (TOR 1.13; MP 19-06; RA 9470 and the NAP General Records Disposition Schedule): every kind of record
 * the modules keep, by year, under the rule of its records series (see {@link RetentionSchedules}; at least ten years,
 * or permanent), with what is archived and disposed of; and the legal holds that keep records, a whole kind or a single
 * record, from being disposed of. The database refuses deletes of source documents; disposal is the approved, recorded
 * process of {@link RecordsDisposal}, which leaves a tombstone of every record.
 */
@Service
class RetentionService {

    static final String READ = "ops:retention:read";
    static final String HOLD = "ops:retention:hold";
    static final String YEARS_KEY = "ops.retention-years";
    static final int MINIMUM_YEARS = 10;

    private final RetentionFamilies families;
    private final RetentionSchedules schedules;
    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RetentionService(RetentionFamilies families, RetentionSchedules schedules, JdbcClient jdbc, ConfigLookup config, AccessGuard access, CurrentUser currentUser,
            UserDirectory users, BusinessClock clock, AuditTrail audit) {
        this.families = families;
        this.schedules = schedules;
        this.jdbc = jdbc;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** {@code keepThrough} is the last year kept, null when the series is kept permanently. */
    record YearRow(int year, long records, Integer keepThrough, boolean eligible, boolean held) {
    }

    /** The rule a series follows today: its approved schedule version, or the general period. */
    record RuleView(boolean scheduled, String seriesTitle, String grdsItem, Integer retentionYears, boolean permanent, int activeYears,
            boolean postAuditRequired, String legalBasis, String trigger, LocalDate effectiveFrom) {
    }

    record FamilyView(String family, String name, String module, long records, List<YearRow> years, int holds, RuleView rule, String clockRule,
            String settledRule, boolean itemised, long archived, long disposed) {
    }

    record Schedule(Integer retentionYears, boolean retentionSet, int effectiveYears, int scheduledSeries, List<FamilyView> families) {
    }

    record HoldView(UUID id, String family, String recordRef, String reason, String authority, String placedBy, Instant placedAt, String releasedBy,
            Instant releasedAt, String releaseReason) {
    }

    /**
     * The retention schedule: every family with its rule in force today and its records by year. A year is past
     * retention when even its last record's period has run; held years are marked. Without an approved period the
     * legal minimum of ten years applies.
     */
    @Transactional(readOnly = true)
    public Schedule schedule() {
        access.require(READ);
        var today = clock.today();
        var set = config.effective(YEARS_KEY, today).map(v -> Integer.parseInt(v.value().trim()));
        int years = Math.max(MINIMUM_YEARS, set.orElse(MINIMUM_YEARS));
        var holds = activeHolds();
        var counts = new java.util.HashMap<String, long[]>();
        jdbc.sql("SELECT record_family, SUM(CASE WHEN status = 'ARCHIVED' THEN 1 ELSE 0 END), SUM(CASE WHEN status = 'DISPOSED' THEN 1 ELSE 0 END) "
                + "FROM ops.archive_record GROUP BY record_family").query((rs, n) -> counts.put(rs.getString(1), new long[] {rs.getLong(2), rs.getLong(3)})).list();
        var out = families.all().stream().map(f -> {
            var rule = schedules.rule(f.family(), today);
            var familyHold = holds.stream().anyMatch(h -> h.family().equals(f.family()) && h.recordRef() == null);
            var rows = f.byYear().stream().map(y -> {
                Integer keep = rule.permanent() ? null : y.year() + rule.retentionYears();
                return new YearRow(y.year(), y.records(), keep, keep != null && today.getYear() > keep && !familyHold, familyHold);
            }).toList();
            var c = counts.getOrDefault(f.family(), new long[] {0, 0});
            return new FamilyView(f.family(), f.name(), f.module(), rows.stream().mapToLong(YearRow::records).sum(), rows,
                    (int) holds.stream().filter(h -> h.family().equals(f.family())).count(), view(rule), f.clockRule(), f.settledRule(), f.itemised(), c[0], c[1]);
        }).toList();
        return new Schedule(set.orElse(null), set.isPresent(), years, (int) out.stream().filter(f -> f.rule().scheduled()).count(), out);
    }

    static RuleView view(RetentionSchedules.Rule r) {
        return new RuleView(r.scheduled(), r.seriesTitle(), r.grdsItem(), r.retentionYears(), r.permanent(), r.activeYears(), r.postAuditRequired(),
                r.legalBasis(), r.trigger(), r.effectiveFrom());
    }

    @Transactional(readOnly = true)
    public List<HoldView> holds() {
        access.require(READ);
        return jdbc.sql("""
                SELECT public_id, record_family, record_ref, reason, authority, placed_by, placed_at, released_by, released_at, release_reason
                FROM ops.legal_hold ORDER BY CASE WHEN released_at IS NULL THEN 0 ELSE 1 END, placed_at DESC""").query((rs, n) -> {
                    Long rel = rs.getObject(8, Long.class);
                    var relAt = rs.getObject(9, LocalDateTime.class);
                    return new HoldView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), name(rs.getLong(6)),
                            rs.getObject(7, LocalDateTime.class).toInstant(ZoneOffset.UTC), rel == null ? null : name(rel),
                            relAt == null ? null : relAt.toInstant(ZoneOffset.UTC), rs.getString(10));
                }).list();
    }

    /**
     * The hold in force on a record, if any: one on its whole family, or one naming the record by its number or key
     * (compared ignoring case and spaces at the ends).
     */
    java.util.Optional<HoldView> holdOn(String family, String ref, String number) {
        return activeHolds().stream().filter(h -> h.family().equals(family) && (h.recordRef() == null || same(h.recordRef(), ref) || same(h.recordRef(), number)))
                .findFirst();
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && a.trim().equalsIgnoreCase(b.trim());
    }

    @Transactional
    public HoldView place(String family, String recordRef, String reason, String authority) {
        access.require(HOLD);
        families.require(family);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ops.legal_hold (public_id, record_family, record_ref, reason, authority, placed_by, placed_at, row_version)
                VALUES (:id, :f, :r, :why, :auth, :by, :at, 0)""").param("id", id).param("f", family)
                .param("r", recordRef == null || recordRef.isBlank() ? null : recordRef.trim()).param("why", reason.trim()).param("auth", authority.trim())
                .param("by", currentUser.requireId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        audit.record(AuditEntry.of("operations", "retention", "LEGAL_HOLD_PLACED").object("LegalHold", id).severity(AuditEntry.Severity.MEDIUM).reason(reason)
                .after(Map.of("family", family, "record", recordRef == null || recordRef.isBlank() ? "all" : recordRef, "authority", authority)).build());
        return holds().stream().filter(h -> h.id().equals(id)).findFirst().orElseThrow();
    }

    /** Releasing a hold needs someone other than the person who placed it (enforced by the database too). */
    @Transactional
    public HoldView release(UUID id, String reason) {
        access.require(HOLD);
        var placedBy = jdbc.sql("SELECT placed_by FROM ops.legal_hold WHERE public_id = :id AND released_at IS NULL").param("id", id).query(Long.class)
                .optional().orElseThrow(() -> new Errors.NotFound("Legal hold in force"));
        var me = currentUser.requireId();
        if (placedBy == me) {
            throw new Errors.SodViolation("SOD-HOLD", "A legal hold is released by someone other than the person who placed it");
        }
        jdbc.sql("UPDATE ops.legal_hold SET released_by = :by, released_at = :at, release_reason = :why, row_version = row_version + 1 WHERE public_id = :id")
                .param("by", me).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).param("why", reason.trim()).param("id", id).update();
        audit.record(AuditEntry.of("operations", "retention", "LEGAL_HOLD_RELEASED").object("LegalHold", id).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).build());
        return holds().stream().filter(h -> h.id().equals(id)).findFirst().orElseThrow();
    }

    List<HoldView> activeHolds() {
        return jdbc.sql("""
                SELECT public_id, record_family, record_ref, reason, authority, placed_by, placed_at
                FROM ops.legal_hold WHERE released_at IS NULL""").query((rs, n) -> new HoldView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), String.valueOf(rs.getLong(6)), rs.getObject(7, LocalDateTime.class).toInstant(ZoneOffset.UTC), null, null, null))
                .list();
    }

    private String name(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User " + id);
    }
}

@RestController
class RetentionController {

    private final RetentionService retention;

    RetentionController(RetentionService retention) {
        this.retention = retention;
    }

    @GetMapping("/api/v1/ops/retention")
    public RetentionService.Schedule schedule() {
        return retention.schedule();
    }

    @GetMapping("/api/v1/ops/legal-holds")
    public List<RetentionService.HoldView> holds() {
        return retention.holds();
    }

    record NewHold(@NotBlank @Size(max = 40) String family, @Size(max = 100) String recordRef, @NotBlank @Size(max = 1000) String reason,
            @NotBlank @Size(max = 300) String authority) {
    }

    @PostMapping("/api/v1/ops/legal-holds")
    public RetentionService.HoldView place(@Valid @RequestBody NewHold body) {
        return retention.place(body.family(), body.recordRef(), body.reason(), body.authority());
    }

    record Release(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/api/v1/ops/legal-holds/{id}/release")
    public RetentionService.HoldView release(@PathVariable UUID id, @Valid @RequestBody Release body) {
        return retention.release(id, body.reason());
    }
}
