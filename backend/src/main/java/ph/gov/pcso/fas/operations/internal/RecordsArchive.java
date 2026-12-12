package ph.gov.pcso.fas.operations.internal;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * The records archive (TOR 1.13; NAP GRDS: records past their active period go to records storage). Finally settled
 * records whose active period under the series rule has run are copied, with their lines, as JSON into the archive in
 * a numbered batch; each copy carries its SHA-256 checksum and the batch one over all of them, so a later check shows
 * nothing was altered. The source record stays where it is (the database refuses its deletion). Archived records are
 * searched by kind, number, date and party; one is viewed with a check of its copy against itself and the live record,
 * and restored to active use with a reason. A disposed record keeps its checksum and tombstone; its copy is cleared.
 */
@Service
class RecordsArchive {

    /** The most records one archive run copies; run again for more. */
    static final int RUN_LIMIT = 5000;
    private static final int PAGE = 500;

    private final JdbcClient jdbc;
    private final RetentionFamilies families;
    private final RetentionSchedules schedules;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final UserDirectory users;
    private final BusinessClock clock;
    private final AuditTrail audit;

    RecordsArchive(JdbcClient jdbc, RetentionFamilies families, RetentionSchedules schedules, AccessGuard access, CurrentUser currentUser, UserDirectory users,
            BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.families = families;
        this.schedules = schedules;
        this.access = access;
        this.currentUser = currentUser;
        this.users = users;
        this.clock = clock;
        this.audit = audit;
    }

    record BatchView(UUID id, String batchNo, String family, String familyName, LocalDate cutoff, int records, String checksum, String createdBy,
            Instant createdAt) {
    }

    record BatchCheck(UUID id, String batchNo, boolean intact, int records, String storedChecksum, String computedChecksum, List<String> altered) {
    }

    record ArchivedRow(UUID id, String batchNo, String family, String familyName, String ref, String number, LocalDate date, LocalDate clockDate,
            BigDecimal amount, String party, String checksum, String status, Instant archivedAt, Instant disposedAt) {
    }

    /** One archived record: its copy, whether the copy matches its checksum, and whether the live record still matches. */
    record ArchivedDetail(ArchivedRow record, String content, boolean copyIntact, Boolean liveMatches, String restoredBy, Instant restoredAt,
            String restoreReason, String disposalRequestNo, String napAuthority) {
    }

    /**
     * Copies to the archive the finally settled records of a kind whose active period has run (their retention clock
     * started on or before today less the active years of the series rule), up to {@link #RUN_LIMIT} a run.
     */
    @Transactional
    public BatchView archive(String family) {
        access.require(RetentionSchedules.MANAGE);
        var f = families.requireItemised(family);
        var today = clock.today();
        var rule = schedules.rule(f.family(), today);
        var cutoff = today.minusYears(rule.activeYears());
        var done = new HashSet<>(jdbc.sql("SELECT record_ref FROM ops.archive_record WHERE record_family = :f AND status IN ('ARCHIVED', 'DISPOSED')")
                .param("f", f.family()).query(String.class).list());
        var picked = new ArrayList<RetainedRecords.Item>();
        for (int offset = 0; picked.size() < RUN_LIMIT; offset += PAGE) {
            var page = f.items(RetainedRecords.Query.page(cutoff, true, offset, PAGE));
            page.stream().filter(i -> i.clockDate() != null && !done.contains(i.ref())).limit(RUN_LIMIT - picked.size()).forEach(picked::add);
            if (page.size() < PAGE) {
                break;
            }
        }
        if (picked.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_ARCHIVE", "No " + f.name().toLowerCase(java.util.Locale.ROOT)
                    + " are finally settled and past their active period of " + rule.activeYears() + " year(s) and not yet archived");
        }
        var me = currentUser.requireId();
        var at = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        var batchId = UUID.randomUUID();
        var batchNo = nextNumber("ARC", "ops.archive_batch", "batch_no", today.getYear());
        var hashes = new ArrayList<String>();
        record Copy(RetainedRecords.Item item, String content, String sha) {
        }
        var copies = new ArrayList<Copy>();
        for (var i : picked) {
            var content = f.content(i.ref()).orElseThrow(() -> new IllegalStateException(f.family() + " " + i.ref() + " has no content"));
            var sha = sha256(content);
            hashes.add(sha);
            copies.add(new Copy(i, content, sha));
        }
        var batchSha = sha256(String.join("\n", hashes));
        jdbc.sql("""
                INSERT INTO ops.archive_batch (public_id, batch_no, record_family, cutoff_date, records, batch_sha256, created_by, created_at)
                VALUES (:id, :no, :f, :cut, :n, :sha, :by, :at)""").param("id", batchId).param("no", batchNo).param("f", f.family()).param("cut", cutoff)
                .param("n", copies.size()).param("sha", batchSha).param("by", me).param("at", at).update();
        var batch = jdbc.sql("SELECT id FROM ops.archive_batch WHERE public_id = :id").param("id", batchId).query(Long.class).single();
        for (var c : copies) {
            jdbc.sql("""
                    INSERT INTO ops.archive_record (public_id, batch_id, record_family, record_ref, record_no, record_date, clock_date, amount, party, content,
                        content_sha256, status, archived_at, row_version)
                    VALUES (:id, :b, :f, :ref, :no, :d, :clock, :amt, :party, :content, :sha, 'ARCHIVED', :at, 0)""").param("id", UUID.randomUUID())
                    .param("b", batch).param("f", f.family()).param("ref", c.item().ref()).param("no", cut(c.item().number(), 300))
                    .param("d", c.item().date()).param("clock", c.item().clockDate()).param("amt", c.item().amount()).param("party", cut(c.item().party(), 400))
                    .param("content", c.content()).param("sha", c.sha()).param("at", at).update();
        }
        audit.record(AuditEntry.of("operations", "retention", "RECORDS_ARCHIVED").object("ArchiveBatch", batchId).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("batch", batchNo, "family", f.family(), "records", copies.size(), "sha256", batchSha, "cutoff", cutoff.toString())).build());
        return batches().stream().filter(b -> b.id().equals(batchId)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<BatchView> batches() {
        access.require(RetentionService.READ);
        return jdbc.sql("""
                SELECT public_id, batch_no, record_family, cutoff_date, records, batch_sha256, created_by, created_at FROM ops.archive_batch
                ORDER BY created_at DESC, id DESC""").query((rs, n) -> new BatchView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                families.name(rs.getString(3)), rs.getObject(4, LocalDate.class), rs.getInt(5), rs.getString(6), name(rs.getLong(7)),
                RetentionSchedules.utc(rs.getObject(8, LocalDateTime.class)))).list();
    }

    /** Recomputes every record's checksum from its copy, and the batch's from the records'. */
    @Transactional(readOnly = true)
    public BatchCheck verify(UUID batchId) {
        access.require(RetentionService.READ);
        var b = jdbc.sql("SELECT id, batch_no, batch_sha256, records FROM ops.archive_batch WHERE public_id = :id").param("id", batchId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Archive batch"));
        var altered = new ArrayList<String>();
        var hashes = new ArrayList<String>();
        jdbc.sql("SELECT record_no, content, content_sha256 FROM ops.archive_record WHERE batch_id = :b ORDER BY id").param("b", b[0]).query((rs, n) -> {
            var content = rs.getString(2);
            var stored = rs.getString(3);
            hashes.add(stored);
            if (content != null && !sha256(content).equals(stored)) {
                altered.add(rs.getString(1));
            }
            return null;
        }).list();
        var computed = sha256(String.join("\n", hashes));
        var intact = altered.isEmpty() && computed.equals(b[2]) && hashes.size() == (int) b[3];
        return new BatchCheck(batchId, (String) b[1], intact, hashes.size(), (String) b[2], computed, altered);
    }

    /** Archived records by kind, number, date and party (blank criteria are left out), newest first, at most 500. */
    @Transactional(readOnly = true)
    public List<ArchivedRow> search(String family, String number, LocalDate from, LocalDate to, String party, String status) {
        access.require(RetentionService.READ);
        var sql = new StringBuilder(SELECT + " WHERE 1 = 1");
        var params = new LinkedHashMap<String, Object>();
        if (family != null && !family.isBlank()) {
            sql.append(" AND r.record_family = :f");
            params.put("f", family);
        }
        if (number != null && !number.isBlank()) {
            sql.append(" AND r.record_no LIKE :no");
            params.put("no", "%" + like(number.trim()) + "%");
        }
        if (from != null) {
            sql.append(" AND r.record_date >= :from");
            params.put("from", from);
        }
        if (to != null) {
            sql.append(" AND r.record_date <= :to");
            params.put("to", to);
        }
        if (party != null && !party.isBlank()) {
            sql.append(" AND r.party LIKE :party");
            params.put("party", "%" + like(party.trim()) + "%");
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND r.status = :s");
            params.put("s", status);
        }
        sql.append(" ORDER BY r.record_date DESC, r.id DESC OFFSET 0 ROWS FETCH NEXT 500 ROWS ONLY");
        var spec = jdbc.sql(sql.toString());
        for (var e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec.query((rs, n) -> row(rs)).list();
    }

    /** Every record of a batch, in the order archived. */
    @Transactional(readOnly = true)
    public List<ArchivedRow> inBatch(UUID batchId) {
        access.require(RetentionService.READ);
        return jdbc.sql(SELECT + " WHERE b.public_id = :b ORDER BY r.id").param("b", batchId).query((rs, n) -> row(rs)).list();
    }

    private static final String SELECT = """
            SELECT r.public_id, b.batch_no, r.record_family, r.record_ref, r.record_no, r.record_date, r.clock_date, r.amount, r.party, r.content_sha256,
                   r.status, r.archived_at, r.disposed_at, r.id
            FROM ops.archive_record r JOIN ops.archive_batch b ON b.id = r.batch_id""";

    private ArchivedRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ArchivedRow(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), families.name(rs.getString(3)), rs.getString(4), rs.getString(5),
                rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class), rs.getBigDecimal(8), rs.getString(9), rs.getString(10), rs.getString(11),
                RetentionSchedules.utc(rs.getObject(12, LocalDateTime.class)), RetentionSchedules.utc(rs.getObject(13, LocalDateTime.class)));
    }

    @Transactional(readOnly = true)
    public ArchivedDetail view(UUID id) {
        access.require(RetentionService.READ);
        var r = jdbc.sql(SELECT + " WHERE r.public_id = :id").param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Archived record"));
        var extra = jdbc.sql("""
                SELECT r.content, r.restored_by, r.restored_at, r.restore_reason,
                       (SELECT TOP 1 CONCAT(d.request_no, '|', d.nap_authority_no, ' of ', CONVERT(NVARCHAR(10), d.nap_authority_date, 23))
                        FROM ops.disposal_item i JOIN ops.disposal_request d ON d.id = i.request_id
                        WHERE i.archive_record_id = r.id AND d.status = 'APPROVED')
                FROM ops.archive_record r WHERE r.public_id = :id""").param("id", id).query((rs, n) -> new Object[] {rs.getString(1), rs.getObject(2, Long.class),
                rs.getObject(3, LocalDateTime.class), rs.getString(4), rs.getString(5)}).single();
        var content = (String) extra[0];
        var intact = content != null && sha256(content).equals(r.checksum());
        Boolean live = null;
        if (content != null) {
            var f = families.require(r.family());
            live = f.content(r.ref()).map(c -> sha256(c).equals(r.checksum())).orElse(false);
        }
        var disposal = (String) extra[4];
        return new ArchivedDetail(r, content, intact, live, extra[1] == null ? null : name((Long) extra[1]), RetentionSchedules.utc((LocalDateTime) extra[2]),
                (String) extra[3], disposal == null ? null : disposal.substring(0, disposal.indexOf('|')),
                disposal == null ? null : disposal.substring(disposal.indexOf('|') + 1));
    }

    /**
     * Returns an archived record to active use (e.g. needed again for a case or an audit): its copy is checked first and
     * kept, so the history shows it; the record may be archived again later. Disposed records cannot be restored.
     */
    @Transactional
    public ArchivedDetail restore(UUID id, String reason) {
        access.require(RetentionSchedules.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Say why the record is needed again");
        }
        var d = view(id);
        if (!"ARCHIVED".equals(d.record().status())) {
            throw new Errors.Conflict("NOT_ARCHIVED", d.record().status().equals("DISPOSED") ? "A disposed record cannot be restored; its tombstone remains"
                    : "The record is already back in active use");
        }
        if (!d.copyIntact()) {
            throw new Errors.Conflict("ARCHIVE_ALTERED", "The archived copy no longer matches its checksum; report it to the records officer and the auditor");
        }
        var pending = jdbc.sql("""
                SELECT COUNT(*) FROM ops.disposal_item i JOIN ops.disposal_request q ON q.id = i.request_id JOIN ops.archive_record r ON r.id = i.archive_record_id
                WHERE r.public_id = :id AND q.status = 'PENDING_APPROVAL'""").param("id", id).query(Integer.class).single();
        if (pending > 0) {
            throw new Errors.Conflict("IN_DISPOSAL_REQUEST", "The record is in a disposal request waiting for approval; withdraw or reject the request first");
        }
        jdbc.sql("""
                UPDATE ops.archive_record SET status = 'RESTORED', restored_by = :by, restored_at = :at, restore_reason = :why, row_version = row_version + 1
                WHERE public_id = :id AND status = 'ARCHIVED'""").param("by", currentUser.requireId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC))
                .param("why", reason.trim()).param("id", id).update();
        audit.record(AuditEntry.of("operations", "retention", "ARCHIVED_RECORD_RESTORED").object("ArchivedRecord", id).severity(AuditEntry.Severity.MEDIUM)
                .reason(reason).after(Map.of("family", d.record().family(), "record", String.valueOf(d.record().number()))).build());
        return view(id);
    }

    // --- helpers ---

    /** The next number of a yearly series of this module's own documents, e.g. ARC-2026-0001. */
    String nextNumber(String prefix, String table, String column, int year) {
        var stem = prefix + "-" + year + "-";
        var last = jdbc.sql("SELECT TOP 1 " + column + " FROM " + table + " WITH (UPDLOCK, HOLDLOCK) WHERE " + column + " LIKE :p ORDER BY " + column + " DESC")
                .param("p", stem + "%").query(String.class).optional().orElse(null);
        int next = last == null ? 1 : Integer.parseInt(last.substring(stem.length())) + 1;
        return stem + String.format("%04d", next);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static String like(String s) {
        return s.replace("[", "[[]").replace("%", "[%]").replace("_", "[_]");
    }

    private String name(long id) {
        return users.find(id).map(UserDirectory.UserRef::displayName).orElse("User " + id);
    }
}
