package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;

/**
 * The live status of property transactions (TOR 22.2.1): what is open or waiting for approval, the latest decisions,
 * and every entry made on the property cards, newest first. The page asks again every few seconds with the cursor of
 * the newest entry it has, so only new entries travel.
 */
@Service
class PropertyFeed {

    static final int MAX_ENTRIES = 100;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final UserDirectory users;

    PropertyFeed(JdbcClient jdbc, AccessGuard access, UserDirectory users) {
        this.jdbc = jdbc;
        this.access = access;
        this.users = users;
    }

    /** A kind of transaction and how many are open, e.g. property transfers waiting for approval. */
    record Stage(String kind, String stage, int count) {
    }

    record Decision(String kind, String docNo, String outcome, String decidedBy, Instant decidedAt, String reason) {
    }

    record Entry(long id, Instant at, LocalDate date, String event, String propertyNo, String description, String document, String officeCode,
            BigDecimal amount, String statusAfter, String by) {
    }

    record Feed(List<Stage> open, List<Decision> decisions, List<Entry> entries, long cursor, Instant asOf) {
    }

    @Transactional(readOnly = true)
    public Feed feed(Long after, Instant now) {
        access.require(Fa.READ);
        var names = new HashMap<Long, String>();
        var open = jdbc.sql("""
                SELECT 'Registration' AS kind, 'Waiting for approval' AS stage, COUNT(*) FROM fa.asset WHERE status = 'PENDING'
                UNION ALL SELECT 'Transfer or return', CASE status WHEN 'DRAFT' THEN 'Being prepared' ELSE 'Waiting for approval' END, COUNT(*)
                    FROM fa.property_transfer WHERE status IN ('DRAFT', 'PENDING') GROUP BY status
                UNION ALL SELECT 'Depreciation run', CASE status WHEN 'DRAFT' THEN 'Being prepared' ELSE 'Waiting for approval' END, COUNT(*)
                    FROM fa.depreciation_run WHERE status IN ('DRAFT', 'PENDING') GROUP BY status
                UNION ALL SELECT 'Disposal', CASE status WHEN 'DRAFT' THEN 'Being prepared' ELSE 'Waiting for approval' END, COUNT(*)
                    FROM fa.disposal WHERE status IN ('DRAFT', 'PENDING') GROUP BY status
                UNION ALL SELECT 'Physical count', CASE status WHEN 'OPEN' THEN 'Counting' ELSE 'Waiting for approval' END, COUNT(*)
                    FROM fa.physical_count WHERE status IN ('OPEN', 'PENDING') GROUP BY status
                UNION ALL SELECT 'Impairment', 'Waiting for approval', COUNT(*) FROM fa.impairment WHERE status = 'PENDING'
                UNION ALL SELECT 'Improvement or reclassification', 'Waiting for approval', COUNT(*) FROM fa.asset_adjustment WHERE status = 'PENDING'
                UNION ALL SELECT 'Repair', 'Out for repair', COUNT(*) FROM fa.repair WHERE status = 'OPEN'""")
                .query((rs, n) -> new Stage(rs.getString(1), rs.getString(2), rs.getInt(3))).list().stream().filter(s -> s.count() > 0).toList();

        var since = LocalDateTime.ofInstant(now.minusSeconds(7 * 24 * 3600), ZoneOffset.UTC);
        var decisions = jdbc.sql("""
                SELECT TOP 20 kind, doc_no, status, decided_by, decided_at, decision_reason FROM (
                    SELECT 'Transfer or return' AS kind, doc_no, status, decided_by, decided_at, decision_reason FROM fa.property_transfer
                        WHERE decided_at >= :since AND status IN ('APPROVED', 'REJECTED')
                    UNION ALL SELECT 'Disposal', doc_no, status, decided_by, decided_at, decision_reason FROM fa.disposal
                        WHERE decided_at >= :since AND status IN ('APPROVED', 'REJECTED')
                    UNION ALL SELECT 'Depreciation run', CONVERT(CHAR(7), period_end, 126), status, decided_by, decided_at, decision_reason FROM fa.depreciation_run
                        WHERE decided_at >= :since AND status IN ('POSTED', 'REJECTED')) d
                ORDER BY decided_at DESC""").param("since", since).query((rs, n) -> {
                    Long by = rs.getObject(4, Long.class);
                    var status = rs.getString(3);
                    return new Decision(rs.getString(1), rs.getString(2), "REJECTED".equals(status) ? "Not approved" : "Approved",
                            by == null ? null : name(names, by), rs.getObject(5, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getString(6));
                }).list();

        var entries = jdbc.sql("""
                SELECT TOP (:max) e.id, e.created_at, e.event_date, e.event_type, a.property_no, a.description, e.doc_type, e.doc_no, u.code, e.amount,
                    e.status_after, e.created_by
                FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id LEFT JOIN org.v_unit u ON u.id = e.org_unit_id
                WHERE e.id > :after ORDER BY e.id DESC""").param("max", MAX_ENTRIES).param("after", after == null ? 0L : after).query((rs, n) -> {
                    Long by = rs.getObject(12, Long.class);
                    var amount = rs.getBigDecimal(10);
                    var doc = rs.getString(7) == null ? rs.getString(8) : rs.getString(8) == null ? rs.getString(7) : rs.getString(7) + " " + rs.getString(8);
                    return new Entry(rs.getLong(1), rs.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getObject(3, LocalDate.class),
                            event(rs.getString(4)), rs.getString(5), rs.getString(6), doc, rs.getString(9),
                            amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP), rs.getString(11), by == null ? "System" : name(names, by));
                }).list();
        var cursor = entries.isEmpty() ? (after == null ? 0L : after) : entries.get(0).id();
        return new Feed(open, decisions, new ArrayList<>(entries), cursor, now);
    }

    static String event(String type) {
        return switch (type) {
            case "ACQUIRED" -> "Registered";
            case "ISSUED" -> "Issued to a custodian";
            case "RETURNED" -> "Returned to storage";
            case "TRANSFERRED" -> "Transferred";
            case "STATUS" -> "Status changed";
            case "DEPRECIATED" -> "Depreciated";
            case "DISPOSED" -> "Disposed";
            case "VOIDED" -> "Voided";
            default -> "Updated";
        };
    }

    private String name(HashMap<Long, String> names, long id) {
        return names.computeIfAbsent(id, k -> users.find(k).map(UserDirectory.UserRef::displayName).orElse("User " + k));
    }
}
