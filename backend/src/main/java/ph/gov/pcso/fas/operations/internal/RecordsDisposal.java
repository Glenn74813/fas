package ph.gov.pcso.fas.operations.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Disposal of records (TOR 1.13; RA 9470; NAP GRDS, General Circular No. 5, s. 2023). Only archived records may be
 * disposed of, and only when their retention period has run, their series is not permanent, no legal hold covers them
 * (the kind or the record), no COA notice on them is open, and, for financial records, COA has post-audited their year.
 * A request names NAP's authority to dispose and the method; someone other than the requester approves it, and every
 * record is checked again at approval. On approval each record's archive copy is cleared but its tombstone stays
 * (number, date, amount, party, checksum and the authority), the COA auditor is told in the system, and the
 * certificate of disposal is printed for NAP, COA and the records officer. Source documents stay in the database,
 * which refuses their deletion, now marked disposed in the archive register.
 */
@Service
class RecordsDisposal {

    static final String WITNESS = "ops:retention:witness";
    static final int CANDIDATE_LIMIT = 5000;

    private final JdbcClient jdbc;
    private final RetentionFamilies families;
    private final RetentionSchedules schedules;
    private final RetentionService retention;
    private final RecordsArchive archive;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final NotificationApi notifications;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RecordsDisposal(JdbcClient jdbc, RetentionFamilies families, RetentionSchedules schedules, RetentionService retention, RecordsArchive archive,
            AccessGuard access, CurrentUser currentUser, UserDirectory users, NotificationApi notifications, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.families = families;
        this.schedules = schedules;
        this.retention = retention;
        this.archive = archive;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.notifications = notifications;
        this.clock = clock;
        this.audit = audit;
    }

    /** An archived record and whether it may be disposed of today; {@code keptBecause} says why not. */
    record Candidate(UUID archiveId, String ref, String number, LocalDate date, LocalDate clockDate, BigDecimal amount, String party, String checksum,
            LocalDate keepUntil, boolean eligible, String keptBecause) {
    }

    record RequestView(UUID id, String requestNo, String family, String familyName, String napAuthorityNo, LocalDate napAuthorityDate, String method,
            int records, BigDecimal totalAmount, String status, String reason, String requestedBy, Instant requestedAt, String decidedBy, Instant decidedAt,
            String decisionReason, Instant coaNotifiedAt) {
    }

    record ItemView(UUID archiveId, String ref, String number, LocalDate date, BigDecimal amount, String party, String checksum, Instant disposedAt) {
    }

    record RequestDetail(RequestView request, List<ItemView> items) {
    }

    record NewRequest(String family, List<UUID> records, String napAuthorityNo, LocalDate napAuthorityDate, String method, String reason) {
    }

    /** The archived records of a kind with, for each, whether it may be disposed of today and if not, why. */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(String family) {
        access.require(RetentionService.READ);
        return evaluate(family, null);
    }

    private List<Candidate> evaluate(String family, Long ownRequest) {
        var f = families.requireItemised(family);
        var today = clock.today();
        var rule = schedules.rule(f.family(), today);
        var unsettled = families.unsettledAuditReferences();
        var audited = new HashSet<>(jdbc.sql("SELECT year_no FROM ops.post_audited_year").query(Integer.class).list());
        var pending = new HashMap<Long, String>();
        jdbc.sql("""
                SELECT i.archive_record_id, q.request_no FROM ops.disposal_item i JOIN ops.disposal_request q ON q.id = i.request_id
                WHERE q.status = 'PENDING_APPROVAL' AND q.record_family = :f AND q.id <> :own""").param("f", f.family()).param("own", ownRequest == null ? -1L : ownRequest)
                .query((rs, n) -> pending.put(rs.getLong(1), rs.getString(2))).list();
        return jdbc.sql("""
                SELECT TOP (:lim) id, public_id, record_ref, record_no, record_date, clock_date, amount, party, content_sha256
                FROM ops.archive_record WHERE record_family = :f AND status = 'ARCHIVED' ORDER BY clock_date, id""").param("lim", CANDIDATE_LIMIT)
                .param("f", f.family()).query((rs, n) -> {
                    var number = rs.getString(4);
                    var date = rs.getObject(5, LocalDate.class);
                    var clockDate = rs.getObject(6, LocalDate.class);
                    var keepUntil = rule.keepUntil(clockDate);
                    var ref = rs.getString(3);
                    String why = null;
                    if (rule.permanent()) {
                        why = "Kept permanently" + (rule.grdsItem() == null ? "" : " (" + rule.grdsItem() + ")");
                    } else if (!today.isAfter(keepUntil)) {
                        why = "Within its retention period until " + keepUntil;
                    } else {
                        var hold = retention.holdOn(f.family(), ref, number);
                        if (hold.isPresent()) {
                            why = "Legal hold: " + hold.get().authority();
                        } else if (number != null && unsettled.contains(number.trim().toUpperCase(Locale.ROOT))) {
                            why = "A COA notice on it is still open";
                        } else if (rule.postAuditRequired() && !audited.contains((date == null ? clockDate : date).getYear())) {
                            why = (date == null ? clockDate : date).getYear() + " is not yet post-audited by COA";
                        } else if (pending.containsKey(rs.getLong(1))) {
                            why = "In disposal request " + pending.get(rs.getLong(1));
                        }
                    }
                    return new Candidate(rs.getObject(2, UUID.class), ref, number, date, clockDate, rs.getBigDecimal(7), rs.getString(8), rs.getString(9), keepUntil,
                            why == null, why);
                }).list();
    }

    /** A disposal request for the chosen archived records (none chosen: every one that may be disposed of today). */
    @Transactional
    public RequestDetail request(NewRequest in) {
        access.require(RetentionSchedules.MANAGE);
        var f = families.requireItemised(in.family());
        if (in.napAuthorityNo() == null || in.napAuthorityNo().isBlank() || in.napAuthorityDate() == null) {
            throw new Errors.RuleViolation("NAP_AUTHORITY_REQUIRED", "Give the National Archives' authority to dispose of the records, with its date");
        }
        if (in.napAuthorityDate().isAfter(clock.today())) {
            throw new Errors.RuleViolation("NAP_AUTHORITY_DATE", "The authority's date cannot be in the future");
        }
        if (in.method() == null || !Set.of("SHREDDING", "PULPING", "ERASURE").contains(in.method())) {
            throw new Errors.RuleViolation("METHOD_REQUIRED", "Choose how the records are destroyed: shredding, pulping or erasure");
        }
        if (in.reason() == null || in.reason().isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the records are disposed of");
        }
        var all = evaluate(f.family(), null);
        List<Candidate> chosen;
        if (in.records() == null || in.records().isEmpty()) {
            chosen = all.stream().filter(Candidate::eligible).toList();
        } else {
            var byId = new HashMap<UUID, Candidate>();
            all.forEach(c -> byId.put(c.archiveId(), c));
            chosen = new ArrayList<>();
            var refused = new ArrayList<String>();
            for (var id : new java.util.LinkedHashSet<>(in.records())) {
                var c = byId.get(id);
                if (c == null) {
                    refused.add("a record that is not in the archive (or already disposed of or restored)");
                } else if (!c.eligible()) {
                    refused.add(c.number() + ": " + c.keptBecause());
                } else {
                    chosen.add(c);
                }
            }
            if (!refused.isEmpty()) {
                throw new Errors.RuleViolation("NOT_ELIGIBLE", "These records may not be disposed of: " + String.join("; ", refused.stream().limit(5).toList())
                        + (refused.size() > 5 ? " and " + (refused.size() - 5) + " more" : ""));
            }
        }
        if (chosen.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_ELIGIBLE", "No archived " + f.name().toLowerCase(Locale.ROOT) + " may be disposed of today");
        }
        var me = currentUser.requireId();
        var id = UUID.randomUUID();
        var no = archive.nextNumber("RDR", "ops.disposal_request", "request_no", clock.today().getYear());
        var total = chosen.stream().map(Candidate::amount).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        jdbc.sql("""
                INSERT INTO ops.disposal_request (public_id, request_no, record_family, nap_authority_no, nap_authority_date, disposal_method, records, total_amount,
                    status, reason, requested_by, requested_at, row_version)
                VALUES (:id, :no, :f, :nap, :napd, :m, :n, :total, 'PENDING_APPROVAL', :why, :by, :at, 0)""").param("id", id).param("no", no)
                .param("f", f.family()).param("nap", in.napAuthorityNo().trim()).param("napd", in.napAuthorityDate()).param("m", in.method())
                .param("n", chosen.size()).param("total", total).param("why", in.reason().trim()).param("by", me).param("at", now()).update();
        var requestId = jdbc.sql("SELECT id FROM ops.disposal_request WHERE public_id = :id").param("id", id).query(Long.class).single();
        for (var c : chosen) {
            jdbc.sql("""
                    INSERT INTO ops.disposal_item (request_id, archive_record_id, record_family, record_ref, record_no, record_date, amount, party, content_sha256)
                    SELECT :r, r.id, r.record_family, r.record_ref, r.record_no, r.record_date, r.amount, r.party, r.content_sha256
                    FROM ops.archive_record r WHERE r.public_id = :a""").param("r", requestId).param("a", c.archiveId()).update();
        }
        audit.record(AuditEntry.of("operations", "retention", "DISPOSAL_REQUESTED").object("DisposalRequest", id).severity(AuditEntry.Severity.MEDIUM)
                .reason(in.reason()).after(Map.of("request", no, "family", f.family(), "records", chosen.size(), "napAuthority", in.napAuthorityNo())).build());
        for (var u : users.holders(RetentionSchedules.APPROVE, AccessGuard.Scope.ANY)) {
            if (u.id() != me) {
                notifications.notify(new NotificationApi.Notice(u.id(), "RETENTION", "Records disposal request " + no + " waits for your approval",
                        chosen.size() + " archived " + f.name().toLowerCase(Locale.ROOT) + " under NAP authority " + in.napAuthorityNo().trim() + ".",
                        "/records-retention?tab=disposal"));
            }
        }
        return detail(id);
    }

    /**
     * Approval by someone other than the requester. Every record is checked again (a hold placed or a COA notice opened
     * since the request refuses the approval); then the archive copies are cleared, the tombstones dated, and the COA
     * auditor and the requester told.
     */
    @Transactional
    public RequestDetail approve(UUID id, String reason) {
        access.require(RetentionSchedules.APPROVE);
        var q = pending(id);
        var me = currentUser.requireId();
        if (q.requestedBy() == me) {
            throw new Errors.SodViolation("SOD-06", "A disposal request is approved by someone other than the person who prepared it");
        }
        var now = evaluate(q.family(), q.id());
        var byId = new HashMap<UUID, Candidate>();
        now.forEach(c -> byId.put(c.archiveId(), c));
        var items = detail(id).items();
        var refused = new ArrayList<String>();
        for (var i : items) {
            var c = byId.get(i.archiveId());
            if (c == null) {
                refused.add(i.number() + ": no longer in the archive");
            } else if (!c.eligible()) {
                refused.add(i.number() + ": " + c.keptBecause());
            }
        }
        if (!refused.isEmpty()) {
            throw new Errors.RuleViolation("NOT_ELIGIBLE", "The request cannot be approved: " + String.join("; ", refused.stream().limit(5).toList())
                    + (refused.size() > 5 ? " and " + (refused.size() - 5) + " more" : "") + ". Reject it and prepare a new one");
        }
        var at = now();
        jdbc.sql("""
                UPDATE r SET r.status = 'DISPOSED', r.content = NULL, r.disposed_at = :at, r.row_version = r.row_version + 1
                FROM ops.archive_record r JOIN ops.disposal_item i ON i.archive_record_id = r.id WHERE i.request_id = :q AND r.status = 'ARCHIVED'""")
                .param("at", at).param("q", q.id()).update();
        jdbc.sql("UPDATE ops.disposal_item SET disposed_at = :at WHERE request_id = :q").param("at", at).param("q", q.id()).update();
        jdbc.sql("""
                UPDATE ops.disposal_request SET status = 'APPROVED', decided_by = :by, decided_at = :at, decision_reason = :why, coa_notified_at = :at,
                    row_version = row_version + 1 WHERE id = :q""").param("by", me).param("at", at).param("why", blank(reason)).param("q", q.id()).update();
        var d = detail(id);
        audit.record(AuditEntry.of("operations", "retention", "RECORDS_DISPOSED").object("DisposalRequest", id).severity(AuditEntry.Severity.HIGH)
                .reason(reason == null || reason.isBlank() ? "Approved" : reason).after(Map.of("request", d.request().requestNo(), "family", q.family(),
                        "records", items.size(), "napAuthority", d.request().napAuthorityNo())).build());
        var subject = "Records disposed of: " + d.request().requestNo();
        var body = items.size() + " " + families.name(q.family()).toLowerCase(Locale.ROOT) + " disposed of under NAP authority " + d.request().napAuthorityNo()
                + " of " + d.request().napAuthorityDate() + " by " + words(d.request().method()) + ". The certificate of disposal is ready to print.";
        var told = new HashSet<Long>();
        for (var u : users.holders(WITNESS, AccessGuard.Scope.ANY)) {
            if (told.add(u.id())) {
                notifications.notify(new NotificationApi.Notice(u.id(), "RETENTION", subject, body, "/records-retention?tab=disposal"));
            }
        }
        if (told.add(q.requestedBy())) {
            notifications.notify(new NotificationApi.Notice(q.requestedBy(), "RETENTION", subject, body, "/records-retention?tab=disposal"));
        }
        return d;
    }

    @Transactional
    public RequestDetail reject(UUID id, String reason) {
        access.require(RetentionSchedules.APPROVE);
        var q = pending(id);
        if (q.requestedBy() == currentUser.requireId()) {
            throw new Errors.SodViolation("SOD-06", "The requester withdraws a request; someone else rejects it");
        }
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the request is rejected");
        }
        jdbc.sql("""
                UPDATE ops.disposal_request SET status = 'REJECTED', decided_by = :by, decided_at = :at, decision_reason = :why, row_version = row_version + 1
                WHERE id = :q""").param("by", currentUser.requireId()).param("at", now()).param("why", reason.trim()).param("q", q.id()).update();
        audit.record(AuditEntry.of("operations", "retention", "DISPOSAL_REJECTED").object("DisposalRequest", id).reason(reason).build());
        notifications.notify(new NotificationApi.Notice(q.requestedBy(), "RETENTION", "Records disposal request rejected", reason.trim(),
                "/records-retention?tab=disposal"));
        return detail(id);
    }

    @Transactional
    public RequestDetail withdraw(UUID id) {
        access.require(RetentionSchedules.MANAGE);
        var q = pending(id);
        if (q.requestedBy() != currentUser.requireId()) {
            throw new Errors.Forbidden("Only the requester withdraws a disposal request");
        }
        jdbc.sql("UPDATE ops.disposal_request SET status = 'WITHDRAWN', row_version = row_version + 1 WHERE id = :q").param("q", q.id()).update();
        audit.record(AuditEntry.of("operations", "retention", "DISPOSAL_WITHDRAWN").object("DisposalRequest", id).build());
        return detail(id);
    }

    private record Pending(long id, String family, long requestedBy) {
    }

    private Pending pending(UUID id) {
        return jdbc.sql("SELECT id, record_family, requested_by FROM ops.disposal_request WHERE public_id = :id AND status = 'PENDING_APPROVAL'").param("id", id)
                .query((rs, n) -> new Pending(rs.getLong(1), rs.getString(2), rs.getLong(3))).optional()
                .orElseThrow(() -> new Errors.NotFound("Disposal request waiting for approval"));
    }

    @Transactional(readOnly = true)
    public List<RequestView> requests() {
        access.require(RetentionService.READ);
        return jdbc.sql(REQUEST + " ORDER BY q.requested_at DESC, q.id DESC").query((rs, n) -> view(rs)).list();
    }

    @Transactional(readOnly = true)
    public RequestDetail detail(UUID id) {
        access.require(RetentionService.READ);
        var r = jdbc.sql(REQUEST + " WHERE q.public_id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Disposal request"));
        var items = jdbc.sql("""
                SELECT a.public_id, i.record_ref, i.record_no, i.record_date, i.amount, i.party, i.content_sha256, i.disposed_at
                FROM ops.disposal_item i JOIN ops.disposal_request q ON q.id = i.request_id JOIN ops.archive_record a ON a.id = i.archive_record_id
                WHERE q.public_id = :id ORDER BY i.record_date, i.id""").param("id", id).query((rs, n) -> new ItemView(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getString(6), rs.getString(7),
                RetentionSchedules.utc(rs.getObject(8, LocalDateTime.class)))).list();
        return new RequestDetail(r, items);
    }

    private static final String REQUEST = """
            SELECT q.public_id, q.request_no, q.record_family, q.nap_authority_no, q.nap_authority_date, q.disposal_method, q.records, q.total_amount, q.status,
                   q.reason, q.requested_by, q.requested_at, q.decided_by, q.decided_at, q.decision_reason, q.coa_notified_at
            FROM ops.disposal_request q""";

    private RequestView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        Long dec = rs.getObject(13, Long.class);
        return new RequestView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), families.name(rs.getString(3)), rs.getString(4),
                rs.getObject(5, LocalDate.class), rs.getString(6), rs.getInt(7), rs.getBigDecimal(8), rs.getString(9), rs.getString(10), name(rs.getLong(11)),
                RetentionSchedules.utc(rs.getObject(12, LocalDateTime.class)), dec == null ? null : name(dec),
                RetentionSchedules.utc(rs.getObject(14, LocalDateTime.class)), rs.getString(15), RetentionSchedules.utc(rs.getObject(16, LocalDateTime.class)));
    }

    static String words(String method) {
        return method == null ? "" : switch (method) {
            case "SHREDDING" -> "shredding";
            case "PULPING" -> "pulping";
            case "ERASURE" -> "secure erasure";
            default -> method.toLowerCase(Locale.ROOT);
        };
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String name(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User " + id);
    }
}
