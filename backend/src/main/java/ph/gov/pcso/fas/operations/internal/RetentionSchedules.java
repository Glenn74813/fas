package ph.gov.pcso.fas.operations.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
 * The records retention schedule (TOR 1.13; RA 9470; NAP General Records Disposition Schedule, General Circular No. 5,
 * s. 2023): for each records series, the years kept (at least ten) or permanent, the GRDS item and legal basis, when
 * the period starts, and how long records stay in the active database before their archive copy is made. A version is
 * proposed by one person and approved by another, takes effect from a date after the version in force, and is never
 * rewritten. A series without an approved version follows the general period ({@value RetentionService#YEARS_KEY}).
 * Also the years COA has post-audited, which financial records need before they may be disposed of.
 */
@Service
class RetentionSchedules {

    static final String MANAGE = "ops:retention:manage";
    static final String APPROVE = "ops:retention:approve";

    private final JdbcClient jdbc;
    private final RetentionFamilies families;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RetentionSchedules(JdbcClient jdbc, RetentionFamilies families, ConfigLookup config, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.families = families;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    /** The rule a series follows on a day: from its approved version, or the general period when it has none. */
    record Rule(String family, boolean scheduled, String seriesTitle, String grdsItem, Integer retentionYears, boolean permanent, int activeYears,
            boolean postAuditRequired, String legalBasis, String trigger, LocalDate effectiveFrom) {

        /** The last day the record must be kept, or null when kept permanently. */
        LocalDate keepUntil(LocalDate clockDate) {
            return permanent || clockDate == null ? null : clockDate.plusYears(retentionYears);
        }
    }

    record SeriesView(UUID id, String family, String familyName, String seriesTitle, String grdsItem, Integer retentionYears, boolean permanent,
            int activeYears, boolean postAuditRequired, String legalBasis, String trigger, LocalDate effectiveFrom, LocalDate effectiveTo, String status,
            String proposedBy, Instant proposedAt, String proposalReason, String decidedBy, Instant decidedAt, String decisionReason) {
    }

    record Proposal(String family, String seriesTitle, String grdsItem, Integer retentionYears, boolean permanent, int activeYears, boolean postAuditRequired,
            String legalBasis, String trigger, LocalDate effectiveFrom, String reason) {
    }

    record PostAuditedYear(int year, String aarReference, LocalDate aarDate, String remarks, String recordedBy, Instant recordedAt) {
    }

    /** The general period: the approved setting, never under ten years. */
    int generalYears(LocalDate on) {
        var set = config.effective(RetentionService.YEARS_KEY, on).map(v -> Integer.parseInt(v.value().trim()));
        return Math.max(RetentionService.MINIMUM_YEARS, set.orElse(RetentionService.MINIMUM_YEARS));
    }

    Rule rule(String family, LocalDate on) {
        return jdbc.sql("""
                SELECT TOP 1 series_title, grds_item, retention_years, permanent, active_years, post_audit_required, legal_basis, retention_trigger, effective_from
                FROM ops.retention_series WHERE record_family = :f AND status = 'APPROVED' AND effective_from <= :d AND (effective_to IS NULL OR effective_to >= :d)
                ORDER BY effective_from DESC""").param("f", family).param("d", on)
                .query((rs, n) -> new Rule(family, true, rs.getString(1), rs.getString(2), rs.getObject(3, Integer.class), rs.getBoolean(4), rs.getInt(5),
                        rs.getBoolean(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDate.class)))
                .optional().orElseGet(() -> {
                    int years = generalYears(on);
                    return new Rule(family, false, null, null, years, false, years, true, "TOR 1.13; MP 19-06: the general retention period (at least ten years)",
                            "after the record is finally settled", null);
                });
    }

    @Transactional(readOnly = true)
    public List<SeriesView> versions(String family) {
        access.require(RetentionService.READ);
        return jdbc.sql("""
                SELECT public_id, record_family, series_title, grds_item, retention_years, permanent, active_years, post_audit_required, legal_basis,
                       retention_trigger, effective_from, effective_to, status, proposed_by, proposed_at, proposal_reason, decided_by, decided_at, decision_reason
                FROM ops.retention_series WHERE record_family LIKE :f
                ORDER BY record_family, effective_from DESC, proposed_at DESC""").param("f", family == null || family.isBlank() ? "%" : family)
                .query((rs, n) -> {
                    Long dec = rs.getObject(17, Long.class);
                    var decAt = rs.getObject(18, LocalDateTime.class);
                    var fam = rs.getString(2);
                    return new SeriesView(rs.getObject(1, UUID.class), fam, families.name(fam), rs.getString(3), rs.getString(4), rs.getObject(5, Integer.class),
                            rs.getBoolean(6), rs.getInt(7), rs.getBoolean(8), rs.getString(9), rs.getString(10), rs.getObject(11, LocalDate.class),
                            rs.getObject(12, LocalDate.class), rs.getString(13), name(rs.getLong(14)), utc(rs.getObject(15, LocalDateTime.class)), rs.getString(16),
                            dec == null ? null : name(dec), decAt == null ? null : utc(decAt), rs.getString(19));
                }).list();
    }

    @Transactional
    public SeriesView propose(Proposal p) {
        access.require(MANAGE);
        families.require(p.family());
        validate(p);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ops.retention_series (public_id, record_family, series_title, grds_item, retention_years, permanent, active_years, post_audit_required,
                    legal_basis, retention_trigger, effective_from, status, proposed_by, proposed_at, proposal_reason, row_version)
                VALUES (:id, :f, :title, :grds, :years, :perm, :active, :audit, :basis, :trig, :from, 'PENDING_APPROVAL', :by, :at, :why, 0)""")
                .param("id", id).param("f", p.family()).param("title", p.seriesTitle().trim()).param("grds", p.grdsItem().trim())
                .param("years", p.permanent() ? null : p.retentionYears()).param("perm", p.permanent()).param("active", p.activeYears())
                .param("audit", p.postAuditRequired()).param("basis", p.legalBasis().trim()).param("trig", p.trigger().trim()).param("from", p.effectiveFrom())
                .param("by", currentUser.requireId()).param("at", now()).param("why", p.reason().trim()).update();
        var after = new LinkedHashMap<String, Object>();
        after.put("family", p.family());
        after.put("grds", p.grdsItem());
        after.put("years", p.permanent() ? "permanent" : p.retentionYears());
        after.put("from", p.effectiveFrom().toString());
        audit.record(AuditEntry.of("operations", "retention", "RETENTION_SERIES_PROPOSED").object("RetentionSeries", id).reason(p.reason()).after(after).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Awaiting("Retention rule for " + families.name(p.family()) + " from " + p.effectiveFrom(), APPROVE,
                ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY, currentUser.requireId(), "/records-retention"));
        return version(id);
    }

    private static void validate(Proposal p) {
        if (p.seriesTitle() == null || p.seriesTitle().isBlank() || p.grdsItem() == null || p.grdsItem().isBlank()) {
            throw new Errors.RuleViolation("SERIES_REQUIRED", "Name the records series and its item in the NAP General Records Disposition Schedule");
        }
        if (p.legalBasis() == null || p.legalBasis().isBlank() || p.trigger() == null || p.trigger().isBlank()) {
            throw new Errors.RuleViolation("BASIS_REQUIRED", "Give the legal basis and when the retention period starts");
        }
        if (p.reason() == null || p.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State the reason and the authority for the change");
        }
        if (p.effectiveFrom() == null) {
            throw new Errors.RuleViolation("EFFECTIVE_REQUIRED", "Give the date the rule takes effect");
        }
        if (!p.permanent()) {
            if (p.retentionYears() == null || p.retentionYears() < RetentionService.MINIMUM_YEARS || p.retentionYears() > 100) {
                throw new Errors.RuleViolation("RETENTION_TOO_SHORT", "Keep financial records at least 10 years (TOR 1.13), or permanently");
            }
            if (p.activeYears() > p.retentionYears()) {
                throw new Errors.RuleViolation("ACTIVE_TOO_LONG", "The active period cannot be longer than the retention period");
            }
        }
        if (p.activeYears() < 0 || p.activeYears() > 100) {
            throw new Errors.RuleViolation("ACTIVE_INVALID", "Give the years records stay in the active database (0 to 100)");
        }
    }

    /** Tells approvers and preparers (TOR 8.1). */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher noticeEvents;

    private void notice(Object event) {
        if (noticeEvents != null) {
            noticeEvents.publishEvent(event);
        }
    }

    /** Approval by someone other than the proposer; the version in force ends the day before the new one starts. */
    @Transactional
    public SeriesView approve(UUID id, String reason) {
        access.require(APPROVE);
        var v = pending(id);
        var me = currentUser.requireId();
        if (v.proposer == me) {
            throw new Errors.SodViolation("SOD-06", "The proposer of a retention rule cannot approve it");
        }
        var latest = jdbc.sql("SELECT TOP 1 effective_from FROM ops.retention_series WHERE record_family = :f AND status = 'APPROVED' ORDER BY effective_from DESC").param("f", v.family)
                .query(LocalDate.class).optional();
        if (latest.isPresent() && !v.from.isAfter(latest.get())) {
            throw new Errors.Conflict("EFFECTIVE_DATE_NOT_AFTER_CURRENT", "This rule would take effect on " + v.from + ", not after the rule in force from "
                    + latest.get() + "; propose it with a later date");
        }
        jdbc.sql("""
                UPDATE ops.retention_series SET effective_to = :to, row_version = row_version + 1
                WHERE record_family = :f AND status = 'APPROVED' AND (effective_to IS NULL OR effective_to >= :from)""").param("to", v.from.minusDays(1))
                .param("f", v.family).param("from", v.from).update();
        decide(id, "APPROVED", me, reason);
        audit.record(AuditEntry.of("operations", "retention", "RETENTION_SERIES_APPROVED").object("RetentionSeries", id).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).after(Map.of("family", v.family, "from", v.from.toString())).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Retention rule for " + families.name(v.family) + " from " + v.from, true, reason, v.proposer, me, "/records-retention"));
        return version(id);
    }

    @Transactional
    public SeriesView reject(UUID id, String reason) {
        access.require(APPROVE);
        var v = pending(id);
        var me = currentUser.requireId();
        if (v.proposer == me) {
            throw new Errors.SodViolation("SOD-06", "The proposer withdraws a rule; someone else rejects it");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the rule is rejected");
        }
        decide(id, "REJECTED", me, reason);
        audit.record(AuditEntry.of("operations", "retention", "RETENTION_SERIES_REJECTED").object("RetentionSeries", id).reason(reason).build());
        notice(new ph.gov.pcso.fas.shared.approval.ApprovalNotice.Decided("Retention rule for " + families.name(v.family) + " from " + v.from, false, reason, v.proposer, me, "/records-retention"));
        return version(id);
    }

    @Transactional
    public SeriesView withdraw(UUID id) {
        access.require(MANAGE);
        var v = pending(id);
        if (v.proposer != currentUser.requireId()) {
            throw new Errors.Forbidden("Only the proposer withdraws a proposed rule");
        }
        jdbc.sql("UPDATE ops.retention_series SET status = 'WITHDRAWN', row_version = row_version + 1 WHERE public_id = :id").param("id", id).update();
        audit.record(AuditEntry.of("operations", "retention", "RETENTION_SERIES_WITHDRAWN").object("RetentionSeries", id).build());
        return version(id);
    }

    private record Pending(String family, long proposer, LocalDate from) {
    }

    private Pending pending(UUID id) {
        return jdbc.sql("SELECT record_family, proposed_by, effective_from FROM ops.retention_series WHERE public_id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", id).query((rs, n) -> new Pending(rs.getString(1), rs.getLong(2), rs.getObject(3, LocalDate.class))).optional()
                .orElseThrow(() -> new Errors.NotFound("Retention rule waiting for approval"));
    }

    private void decide(UUID id, String status, long by, String reason) {
        jdbc.sql("""
                UPDATE ops.retention_series SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE public_id = :id""").param("s", status).param("by", by).param("at", now()).param("why", reason == null || reason.isBlank() ? null : reason.trim())
                .param("id", id).update();
    }

    private SeriesView version(UUID id) {
        return versions(null).stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
    }

    // --- post-audited years ---

    @Transactional(readOnly = true)
    public List<PostAuditedYear> postAudited() {
        access.require(RetentionService.READ);
        return jdbc.sql("SELECT year_no, aar_reference, aar_date, remarks, recorded_by, recorded_at FROM ops.post_audited_year ORDER BY year_no DESC")
                .query((rs, n) -> new PostAuditedYear(rs.getInt(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), name(rs.getLong(5)),
                        utc(rs.getObject(6, LocalDateTime.class)))).list();
    }

    boolean postAudited(int year) {
        return jdbc.sql("SELECT COUNT(*) FROM ops.post_audited_year WHERE year_no = :y").param("y", year).query(Integer.class).single() > 0;
    }

    /** Records that COA has post-audited a year (its Annual Audit Report on PCSO for the year is received). */
    @Transactional
    public PostAuditedYear recordPostAudit(int year, String aarReference, LocalDate aarDate, String remarks) {
        access.require(MANAGE);
        if (aarReference == null || aarReference.isBlank() || aarDate == null) {
            throw new Errors.RuleViolation("AAR_REQUIRED", "Give the COA Annual Audit Report and its date");
        }
        if (year >= clock.today().getYear() || aarDate.getYear() <= year || aarDate.isAfter(clock.today())) {
            throw new Errors.RuleViolation("YEAR_INVALID", "A year is post-audited after it ends: the report is dated in a later year, not in the future");
        }
        if (postAudited(year)) {
            throw new Errors.Conflict("ALREADY_RECORDED", year + " is already recorded as post-audited");
        }
        jdbc.sql("""
                INSERT INTO ops.post_audited_year (year_no, aar_reference, aar_date, remarks, recorded_by, recorded_at)
                VALUES (:y, :ref, :d, :rem, :by, :at)""").param("y", year).param("ref", aarReference.trim()).param("d", aarDate)
                .param("rem", remarks == null || remarks.isBlank() ? null : remarks.trim()).param("by", currentUser.requireId()).param("at", now()).update();
        audit.record(AuditEntry.of("operations", "retention", "POST_AUDIT_RECORDED").object("PostAuditedYear", year)
                .after(Map.of("aar", aarReference, "date", aarDate.toString())).build());
        return postAudited().stream().filter(p -> p.year() == year).findFirst().orElseThrow();
    }

    // --- helpers ---

    /** Every family's rule in force today, in name order. */
    List<Rule> rules(LocalDate on) {
        return families.all().stream().sorted(Comparator.comparing(RetainedRecords::name)).map(f -> rule(f.family(), on)).toList();
    }

    Optional<SeriesView> inForce(String family) {
        var today = clock.today();
        return versions(family).stream().filter(v -> v.status().equals("APPROVED") && !v.effectiveFrom().isAfter(today)
                && (v.effectiveTo() == null || !v.effectiveTo().isBefore(today))).findFirst();
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private String name(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User " + id);
    }
}
