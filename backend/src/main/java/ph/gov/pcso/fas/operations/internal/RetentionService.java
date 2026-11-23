package ph.gov.pcso.fas.operations.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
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
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Records retention (MP 19-06): the schedule of every kind of record by year under the approved retention period
 * ({@value #YEARS_KEY}, at least ten years), and the legal holds that keep records from being offloaded even after it.
 * The FAS deletes nothing: offloading to archive storage is a DBA procedure for years the schedule shows as eligible.
 */
@Service
class RetentionService {

    static final String READ = "ops:retention:read";
    static final String HOLD = "ops:retention:hold";
    static final String YEARS_KEY = "ops.retention-years";
    static final int MINIMUM_YEARS = 10;

    private final List<RetainedRecords> families;
    private final JdbcClient jdbc;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RetentionService(List<RetainedRecords> families, JdbcClient jdbc, ConfigLookup config, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit) {
        this.families = families;
        this.jdbc = jdbc;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record YearRow(int year, long records, int keepThrough, boolean eligible, boolean held) {
    }

    record FamilyView(String family, String name, long records, List<YearRow> years, int holds) {
    }

    record Schedule(Integer retentionYears, boolean retentionSet, int effectiveYears, List<FamilyView> families) {
    }

    record HoldView(UUID id, String family, String recordRef, String reason, String authority, String placedBy, Instant placedAt, String releasedBy,
            Instant releasedAt, String releaseReason) {
    }

    /** The retention schedule; without an approved period the legal minimum of ten years applies. */
    @Transactional(readOnly = true)
    public Schedule schedule() {
        access.require(READ);
        var today = clock.today();
        var set = config.effective(YEARS_KEY, today).map(v -> Integer.parseInt(v.value().trim()));
        int years = Math.max(MINIMUM_YEARS, set.orElse(MINIMUM_YEARS));
        var holds = activeHolds();
        var out = families.stream().sorted(Comparator.comparing(RetainedRecords::name)).map(f -> {
            var familyHold = holds.stream().anyMatch(h -> h.family().equals(f.family()) && h.recordRef() == null);
            var rows = f.byYear().stream().map(y -> {
                var keep = y.year() + years;
                return new YearRow(y.year(), y.records(), keep, today.getYear() > keep && !familyHold, familyHold);
            }).toList();
            return new FamilyView(f.family(), f.name(), rows.stream().mapToLong(YearRow::records).sum(), rows,
                    (int) holds.stream().filter(h -> h.family().equals(f.family())).count());
        }).toList();
        return new Schedule(set.orElse(null), set.isPresent(), years, out);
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

    @Transactional
    public HoldView place(String family, String recordRef, String reason, String authority) {
        access.require(HOLD);
        if (families.stream().noneMatch(f -> f.family().equals(family))) {
            throw new Errors.RuleViolation("UNKNOWN_FAMILY", "Choose the kind of record to hold");
        }
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ops.legal_hold (public_id, record_family, record_ref, reason, authority, placed_by, placed_at, row_version)
                VALUES (:id, :f, :r, :why, :auth, :by, :at, 0)""").param("id", id).param("f", family)
                .param("r", recordRef == null || recordRef.isBlank() ? null : recordRef.trim()).param("why", reason.trim()).param("auth", authority.trim())
                .param("by", currentUser.requireId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        audit.record(AuditEntry.of("operations", "retention", "LEGAL_HOLD_PLACED").object("LegalHold", id).severity(AuditEntry.Severity.MEDIUM).reason(reason)
                .after(Map.of("family", family, "record", recordRef == null ? "all" : recordRef, "authority", authority)).build());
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

    private List<HoldView> activeHolds() {
        return holds().stream().filter(h -> h.releasedAt() == null).toList();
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
